package com.mangaflow.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.mangaflow.cache.CacheService;
import com.mangaflow.common.BizException;
import com.mangaflow.common.PageResult;
import com.mangaflow.dto.Dtos;
import com.mangaflow.entity.Drama;
import com.mangaflow.entity.GenTask;
import com.mangaflow.mapper.GenTaskMapper;
import com.mangaflow.security.UserContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 生产任务中心：任务状态机 PENDING → RUNNING → SUCCESS / FAILED（可重试）。
 *
 * 设计取舍：
 * - 用「定时扫描 + CAS 抢占」代替 MQ，零中间件即可跑；量级上来后换成 RabbitMQ/Kafka，消费端幂等逻辑不变；
 * - 抢占用 update ... where status='PENDING'，靠数据库行锁保证多实例下只有一个 worker 领到任务；
 * - 另外用缓存分布式锁再兜一层，避免重复计费。
 */
@Slf4j
@Service
public class TaskService {

    private static final DateTimeFormatter DTF = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final List<String> TYPES = List.of("IMAGE", "VIDEO");

    private final GenTaskMapper genTaskMapper;
    private final DramaService dramaService;
    private final CacheService cacheService;
    private final ThreadPoolTaskExecutor aiExecutor;

    public TaskService(GenTaskMapper genTaskMapper, DramaService dramaService,
                       CacheService cacheService,
                       @Qualifier("aiExecutor") ThreadPoolTaskExecutor aiExecutor) {
        this.genTaskMapper = genTaskMapper;
        this.dramaService = dramaService;
        this.cacheService = cacheService;
        this.aiExecutor = aiExecutor;
    }

    public List<Dtos.TaskVO> create(Dtos.TaskCreateReq req) {
        Drama drama = dramaService.require(req.dramaId());
        String type = req.type().toUpperCase();
        if (!TYPES.contains(type)) {
            throw new BizException("任务类型只支持 IMAGE / VIDEO");
        }
        int count = req.count() == null ? 1 : Math.min(Math.max(req.count(), 1), 10);
        List<Dtos.TaskVO> created = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            GenTask t = new GenTask();
            t.setDramaId(drama.getId());
            t.setEpisodeNo(req.episodeNo() == null ? 1 : req.episodeNo());
            t.setType(type);
            t.setStatus("PENDING");
            t.setPrompt(req.prompt());
            t.setParamsJson(req.paramsJson());
            t.setProvider("mock-provider");
            t.setCreditCost("VIDEO".equals(type) ? 5 : 1);
            t.setRetryCount(0);
            t.setCreatedBy(UserContext.userId());
            t.setCreatedAt(LocalDateTime.now());
            genTaskMapper.insert(t);
            created.add(toVO(t));
        }
        return created;
    }

    public PageResult<Dtos.TaskVO> page(long pageNo, long size, Long dramaId, String status) {
        if (dramaId != null) {
            dramaService.require(dramaId);
        }
        Page<GenTask> page = genTaskMapper.selectPage(new Page<>(pageNo, size),
                Wrappers.<GenTask>lambdaQuery()
                        .eq(dramaId != null, GenTask::getDramaId, dramaId)
                        .eq(StringUtils.hasText(status), GenTask::getStatus, status)
                        .orderByDesc(GenTask::getId));
        return PageResult.of(page, this::toVO);
    }

    public void cancel(Long id) {
        GenTask t = require(id);
        if (!"PENDING".equals(t.getStatus()) && !"RUNNING".equals(t.getStatus())) {
            throw new BizException("只有进行中的任务可以取消");
        }
        genTaskMapper.update(null, Wrappers.<GenTask>lambdaUpdate()
                .eq(GenTask::getId, id)
                .set(GenTask::getStatus, "CANCELLED")
                .set(GenTask::getFinishedAt, LocalDateTime.now()));
    }

    public void retry(Long id) {
        GenTask t = require(id);
        if (!"FAILED".equals(t.getStatus())) {
            throw new BizException("只有失败的任务可以重试");
        }
        genTaskMapper.update(null, Wrappers.<GenTask>lambdaUpdate()
                .eq(GenTask::getId, id)
                .set(GenTask::getStatus, "PENDING")
                .set(GenTask::getRetryCount, t.getRetryCount() == null ? 1 : t.getRetryCount() + 1)
                .set(GenTask::getErrorMsg, null)
                .set(GenTask::getFinishedAt, null));
    }

    private GenTask require(Long id) {
        GenTask t = genTaskMapper.selectById(id);
        if (t == null) {
            throw BizException.notFound("任务");
        }
        dramaService.require(t.getDramaId());
        return t;
    }

    /** 每 1.5 秒捞一批待执行任务 */
    @Scheduled(fixedDelay = 1500, initialDelay = 3000)
    public void poll() {
        List<GenTask> pending = genTaskMapper.selectList(Wrappers.<GenTask>lambdaQuery()
                .eq(GenTask::getStatus, "PENDING")
                .orderByAsc(GenTask::getId)
                .last("limit 5"));
        for (GenTask task : pending) {
            String lockKey = "gen:task:" + task.getId();
            if (!cacheService.tryLock(lockKey, Duration.ofMinutes(2))) {
                continue;
            }
            aiExecutor.execute(() -> {
                try {
                    process(task.getId());
                } finally {
                    cacheService.unlock(lockKey);
                }
            });
        }
    }

    private void process(Long id) {
        // CAS 抢占：只有把 PENDING 改成 RUNNING 成功的那一个 worker 才继续
        int claimed = genTaskMapper.update(null, Wrappers.<GenTask>lambdaUpdate()
                .eq(GenTask::getId, id)
                .eq(GenTask::getStatus, "PENDING")
                .set(GenTask::getStatus, "RUNNING")
                .set(GenTask::getStartedAt, LocalDateTime.now()));
        if (claimed == 0) {
            return;
        }
        try {
            // 这里替换成真实的生图/生视频服务调用（即梦 / Seedance / SDXL）
            Thread.sleep(ThreadLocalRandom.current().nextInt(900, 2200));
            boolean fail = ThreadLocalRandom.current().nextInt(100) < 8;
            if (fail) {
                genTaskMapper.update(null, Wrappers.<GenTask>lambdaUpdate()
                        .eq(GenTask::getId, id)
                        .set(GenTask::getStatus, "FAILED")
                        .set(GenTask::getErrorMsg, "上游生成服务超时（模拟）")
                        .set(GenTask::getFinishedAt, LocalDateTime.now()));
            } else {
                genTaskMapper.update(null, Wrappers.<GenTask>lambdaUpdate()
                        .eq(GenTask::getId, id)
                        .set(GenTask::getStatus, "SUCCESS")
                        .set(GenTask::getResultUrl, "https://picsum.photos/seed/mf" + id + "/720/1280")
                        .set(GenTask::getFinishedAt, LocalDateTime.now()));
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            log.error("task process error id={}", id, e);
            genTaskMapper.update(null, Wrappers.<GenTask>lambdaUpdate()
                    .eq(GenTask::getId, id)
                    .set(GenTask::getStatus, "FAILED")
                    .set(GenTask::getErrorMsg, e.getMessage())
                    .set(GenTask::getFinishedAt, LocalDateTime.now()));
        }
    }

    /**
     * 僵尸任务回收：worker 崩溃/重启后，RUNNING 任务没人推进，会永久卡住。
     * 每 60 秒把「RUNNING 且超过 10 分钟未结束」的任务标记失败，允许人工重试。
     * 生产环境更推荐用 MQ 的可见性超时 + 死信队列实现。
     */
    @Scheduled(fixedDelay = 60_000, initialDelay = 15_000)
    public void recoverStale() {
        int n = genTaskMapper.update(null, Wrappers.<GenTask>lambdaUpdate()
                .eq(GenTask::getStatus, "RUNNING")
                .lt(GenTask::getStartedAt, LocalDateTime.now().minusMinutes(10))
                .set(GenTask::getStatus, "FAILED")
                .set(GenTask::getErrorMsg, "执行超时未回调，已自动回收（可重试）")
                .set(GenTask::getFinishedAt, LocalDateTime.now()));
        if (n > 0) {
            log.warn("recovered {} stale RUNNING tasks", n);
        }
    }

    public Dtos.TaskVO toVO(GenTask t) {
        return new Dtos.TaskVO(t.getId(), t.getDramaId(), t.getEpisodeNo(), t.getType(), t.getStatus(),
                t.getPrompt(), t.getResultUrl(), t.getProvider(), t.getErrorMsg(), t.getCreditCost(),
                t.getRetryCount(),
                t.getCreatedAt() == null ? null : t.getCreatedAt().format(DTF),
                t.getFinishedAt() == null ? null : t.getFinishedAt().format(DTF));
    }
}
