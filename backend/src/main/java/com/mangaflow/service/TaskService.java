package com.mangaflow.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.mangaflow.ai.gen.GenErrorCode;
import com.mangaflow.ai.gen.GenException;
import com.mangaflow.ai.gen.GenProvider;
import com.mangaflow.ai.gen.GenRequest;
import com.mangaflow.ai.gen.GenResult;
import com.mangaflow.cache.CacheService;
import com.mangaflow.common.BizException;
import com.mangaflow.common.PageResult;
import com.mangaflow.dto.Dtos;
import com.mangaflow.entity.Drama;
import com.mangaflow.entity.GenTask;
import com.mangaflow.entity.GenTaskAttempt;
import com.mangaflow.mapper.GenTaskAttemptMapper;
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

/**
 * 生产任务中心：任务状态机 PENDING → RUNNING → SUCCESS / FAILED（可重试）。
 *
 * 设计取舍：
 * - 用「定时扫描 + CAS 抢占」代替 MQ，零中间件即可跑；量级上来后换成 RabbitMQ/Kafka，消费端幂等逻辑不变；
 * - 抢占用 update ... where status='PENDING'，靠数据库行锁保证多实例下只有一个 worker 领到任务；
 * - 另外用缓存分布式锁再兜一层，避免重复执行。
 *
 * 生成链路只依赖 {@link GenProvider} 抽象，不认任何具体 provider 类名或 HTTP 细节；
 * 每次尝试在 gen_task_attempt 落一行（只 INSERT，成功/失败时回填一次 finished_at 及结果字段），
 * 失败经由 {@link GenErrorCode} 结构化留痕，error_msg 只存「最近一次」的 hint 供列表直读。
 */
@Slf4j
@Service
public class TaskService {

    private static final DateTimeFormatter DTF = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final List<String> TYPES = List.of("IMAGE", "VIDEO");

    private final GenTaskMapper genTaskMapper;
    private final GenTaskAttemptMapper attemptMapper;
    private final DramaService dramaService;
    private final CacheService cacheService;
    private final ThreadPoolTaskExecutor aiExecutor;
    private final GenProvider genProvider;

    public TaskService(GenTaskMapper genTaskMapper, GenTaskAttemptMapper attemptMapper,
                       DramaService dramaService, CacheService cacheService,
                       @Qualifier("aiExecutor") ThreadPoolTaskExecutor aiExecutor,
                       GenProvider genProvider) {
        this.genTaskMapper = genTaskMapper;
        this.attemptMapper = attemptMapper;
        this.dramaService = dramaService;
        this.cacheService = cacheService;
        this.aiExecutor = aiExecutor;
        this.genProvider = genProvider;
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
            t.setProvider(genProvider.providerName());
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
        // 不再把 error_msg 置空：历史明细在 gen_task_attempt，error_msg 保留「最近一次失败原因」；
        // 重试成功后由成功分支覆盖为空。
        genTaskMapper.update(null, Wrappers.<GenTask>lambdaUpdate()
                .eq(GenTask::getId, id)
                .set(GenTask::getStatus, "PENDING")
                .set(GenTask::getRetryCount, t.getRetryCount() == null ? 1 : t.getRetryCount() + 1)
                .set(GenTask::getFinishedAt, null));
    }

    /** 某任务的全部尝试，按 attempt_no 升序（前端抽屉时间线用） */
    public List<Dtos.AttemptVO> attempts(Long taskId) {
        require(taskId);
        List<GenTaskAttempt> rows = attemptMapper.selectList(Wrappers.<GenTaskAttempt>lambdaQuery()
                .eq(GenTaskAttempt::getTaskId, taskId)
                .orderByAsc(GenTaskAttempt::getAttemptNo));
        return rows.stream().map(this::toAttemptVO).toList();
    }

    /** 诊断：当前任务若因失败停在 FAILED，给出错误码 / hint / 是否可重试 / 最后一次尝试号 */
    public Dtos.DiagnosisVO diagnosis(Long taskId) {
        GenTask t = require(taskId);
        GenTaskAttempt last = attemptMapper.selectOne(Wrappers.<GenTaskAttempt>lambdaQuery()
                .eq(GenTaskAttempt::getTaskId, taskId)
                .orderByDesc(GenTaskAttempt::getAttemptNo)
                .last("limit 1"));
        if (last == null) {
            return new Dtos.DiagnosisVO(taskId, t.getStatus(), null, null, false, null);
        }
        if (!"FAILED".equals(last.getStatus()) || last.getErrorCode() == null) {
            return new Dtos.DiagnosisVO(taskId, t.getStatus(), null, null, false, last.getAttemptNo());
        }
        GenErrorCode code = GenErrorCode.valueOf(last.getErrorCode());
        return new Dtos.DiagnosisVO(taskId, t.getStatus(), code.name(), code.hint(),
                code.retryable(), last.getAttemptNo());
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

    /**
     * 执行单个任务：CAS 抢占 → 落 RUNNING attempt → 调 GenProvider → 回填 attempt 与 gen_task。
     * 包可见，供并发/失败注入等测试直接驱动；生产路径经 {@link #poll()} 触发。
     */
    void process(Long id) {
        GenTask task = genTaskMapper.selectById(id);
        if (task == null) {
            return;
        }
        // CAS 抢占：只有把 PENDING 改成 RUNNING 成功的那个 worker 才继续
        int claimed = genTaskMapper.update(null, Wrappers.<GenTask>lambdaUpdate()
                .eq(GenTask::getId, id)
                .eq(GenTask::getStatus, "PENDING")
                .set(GenTask::getStatus, "RUNNING")
                .set(GenTask::getStartedAt, LocalDateTime.now()));
        if (claimed == 0) {
            return; // 抢锁失败的 worker 不写 attempt
        }

        int attemptNo = (task.getRetryCount() == null ? 0 : task.getRetryCount()) + 1;
        GenTaskAttempt attempt = new GenTaskAttempt();
        attempt.setTaskId(id);
        attempt.setAttemptNo(attemptNo);
        attempt.setProvider(genProvider.providerName());
        attempt.setStatus("RUNNING");
        attempt.setStartedAt(LocalDateTime.now());
        attemptMapper.insert(attempt);

        long start = System.currentTimeMillis();
        try {
            GenResult r = genProvider.generate(
                    new GenRequest(id, task.getType(), task.getPrompt(), task.getParamsJson()));
            int latency = (int) (System.currentTimeMillis() - start);
            finalizeAttempt(attempt.getId(), "SUCCEEDED", null, r.httpStatus(), r.requestId(), latency, null);
            genTaskMapper.update(null, Wrappers.<GenTask>lambdaUpdate()
                    .eq(GenTask::getId, id)
                    .set(GenTask::getStatus, "SUCCESS")
                    .set(GenTask::getResultUrl, r.resultUrl())
                    .set(GenTask::getErrorMsg, null)
                    .set(GenTask::getFinishedAt, LocalDateTime.now()));
        } catch (GenException e) {
            int latency = (int) (System.currentTimeMillis() - start);
            GenErrorCode code = e.code();
            finalizeAttempt(attempt.getId(), "FAILED", code.name(), e.httpStatus(), null, latency,
                    truncate(e.getMessage()));
            failTask(id, code);
        } catch (Exception e) {
            log.error("task process error id={}", id, e);
            int latency = (int) (System.currentTimeMillis() - start);
            GenErrorCode code = GenErrorCode.AI_UPSTREAM_5XX;
            finalizeAttempt(attempt.getId(), "FAILED", code.name(), null, null, latency, truncate(e.getMessage()));
            failTask(id, code);
        }
    }

    private void failTask(Long id, GenErrorCode code) {
        genTaskMapper.update(null, Wrappers.<GenTask>lambdaUpdate()
                .eq(GenTask::getId, id)
                .set(GenTask::getStatus, "FAILED")
                .set(GenTask::getErrorMsg, code.hint())
                .set(GenTask::getFinishedAt, LocalDateTime.now()));
    }

    /** 回填一次：把 RUNNING attempt 落成最终态（finished_at 只写这一次） */
    private void finalizeAttempt(Long attemptId, String status, String errorCode, Integer httpStatus,
                                 String requestId, int latencyMs, String errorDetail) {
        attemptMapper.update(null, Wrappers.<GenTaskAttempt>lambdaUpdate()
                .eq(GenTaskAttempt::getId, attemptId)
                .set(GenTaskAttempt::getStatus, status)
                .set(GenTaskAttempt::getErrorCode, errorCode)
                .set(GenTaskAttempt::getHttpStatus, httpStatus)
                .set(GenTaskAttempt::getRequestId, requestId)
                .set(GenTaskAttempt::getLatencyMs, latencyMs)
                .set(GenTaskAttempt::getErrorDetail, errorDetail)
                .set(GenTaskAttempt::getFinishedAt, LocalDateTime.now()));
    }

    /**
     * 僵尸任务回收：worker 崩溃/重启后，RUNNING 任务没人推进，会永久卡住。
     * 每 60 秒把「RUNNING 且超过 10 分钟未结束」的任务标记失败，补一条 attempt(AI_STALE_RECOVERED)，允许人工重试。
     */
    @Scheduled(fixedDelay = 60_000, initialDelay = 15_000)
    public void recoverStale() {
        List<GenTask> stale = genTaskMapper.selectList(Wrappers.<GenTask>lambdaQuery()
                .eq(GenTask::getStatus, "RUNNING")
                .lt(GenTask::getStartedAt, LocalDateTime.now().minusMinutes(10)));
        int n = 0;
        for (GenTask t : stale) {
            int attemptNo = (t.getRetryCount() == null ? 0 : t.getRetryCount()) + 1;
            GenTaskAttempt existing = attemptMapper.selectOne(Wrappers.<GenTaskAttempt>lambdaQuery()
                    .eq(GenTaskAttempt::getTaskId, t.getId())
                    .eq(GenTaskAttempt::getAttemptNo, attemptNo));
            if (existing != null && "RUNNING".equals(existing.getStatus())) {
                // 进程在执行中崩溃：把这条 RUNNING attempt 落成失败（只回填一次）
                finalizeAttempt(existing.getId(), "FAILED", GenErrorCode.AI_STALE_RECOVERED.name(),
                        null, null, 0, "recovered stale");
            } else if (existing == null) {
                GenTaskAttempt a = new GenTaskAttempt();
                a.setTaskId(t.getId());
                a.setAttemptNo(attemptNo);
                a.setProvider(genProvider.providerName());
                a.setStatus("FAILED");
                a.setErrorCode(GenErrorCode.AI_STALE_RECOVERED.name());
                a.setStartedAt(t.getStartedAt() == null ? LocalDateTime.now() : t.getStartedAt());
                a.setFinishedAt(LocalDateTime.now());
                a.setErrorDetail("recovered stale");
                attemptMapper.insert(a);
            }
            int ok = genTaskMapper.update(null, Wrappers.<GenTask>lambdaUpdate()
                    .eq(GenTask::getId, t.getId())
                    .eq(GenTask::getStatus, "RUNNING")
                    .set(GenTask::getStatus, "FAILED")
                    .set(GenTask::getErrorMsg, GenErrorCode.AI_STALE_RECOVERED.hint())
                    .set(GenTask::getFinishedAt, LocalDateTime.now()));
            n += ok;
        }
        if (n > 0) {
            log.warn("recovered {} stale RUNNING tasks", n);
        }
    }

    private static String truncate(String s) {
        if (s == null) {
            return null;
        }
        return s.length() <= 500 ? s : s.substring(0, 500);
    }

    public Dtos.TaskVO toVO(GenTask t) {
        return new Dtos.TaskVO(t.getId(), t.getDramaId(), t.getEpisodeNo(), t.getType(), t.getStatus(),
                t.getPrompt(), t.getResultUrl(), t.getProvider(), t.getErrorMsg(), t.getCreditCost(),
                t.getRetryCount(),
                t.getCreatedAt() == null ? null : t.getCreatedAt().format(DTF),
                t.getFinishedAt() == null ? null : t.getFinishedAt().format(DTF));
    }

    private Dtos.AttemptVO toAttemptVO(GenTaskAttempt a) {
        return new Dtos.AttemptVO(a.getAttemptNo(), a.getProvider(), a.getRequestId(), a.getStatus(),
                a.getErrorCode(), a.getHttpStatus(), a.getLatencyMs(),
                a.getStartedAt() == null ? null : a.getStartedAt().format(DTF),
                a.getFinishedAt() == null ? null : a.getFinishedAt().format(DTF));
    }
}
