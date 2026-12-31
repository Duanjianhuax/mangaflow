package com.mangaflow.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.mangaflow.ai.gen.FailingGenProvider;
import com.mangaflow.ai.gen.GenErrorCode;
import com.mangaflow.ai.gen.GenProvider;
import com.mangaflow.cache.CacheService;
import com.mangaflow.dto.Dtos;
import com.mangaflow.entity.GenTask;
import com.mangaflow.entity.GenTaskAttempt;
import com.mangaflow.mapper.GenTaskAttemptMapper;
import com.mangaflow.mapper.GenTaskMapper;
import com.mangaflow.security.LoginUser;
import com.mangaflow.security.UserContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A 期失败归因的端到端测试：用显式注入的 FailingGenProvider（非随机、非 sleep）驱动 TaskService，
 * 断言错误码映射、diagnosis、attempt 留痕、一次尝试一行、僵尸回收留痕。
 *
 * 之所以在本包（com.mangaflow.service）：process() 是包可见的，测试直接驱动执行路径，
 * 不依赖 1.5s 定时 poll 的时序。
 */
@SpringBootTest
@ActiveProfiles("test")
class GenFailureIntegrationTest {

    @Autowired private GenTaskMapper taskMapper;
    @Autowired private GenTaskAttemptMapper attemptMapper;
    @Autowired private DramaService dramaService;
    @Autowired private CacheService cacheService;
    @Autowired @Qualifier("aiExecutor") private ThreadPoolTaskExecutor aiExecutor;

    // retry()/attempts()/recoverStale 走 DramaService.require → UserContext.workspaceId()，
    // 测试里没有登录 filter，手工注入一个演示工作区（workspaceId=1）的身份。
    @BeforeEach
    void bindUser() {
        UserContext.set(new LoginUser(1L, "admin", "运营管理员", "ADMIN", 1L));
    }

    @AfterEach
    void clearUser() {
        UserContext.clear();
    }

    /** 用指定（失败注入或 mock）provider 组装一个 TaskService，复用真实 mapper / 锁 / 执行器 */
    private TaskService serviceWith(GenProvider provider) {
        return new TaskService(taskMapper, attemptMapper, dramaService, cacheService, aiExecutor, provider);
    }

    private long newPendingTask() {
        GenTask t = new GenTask();
        t.setDramaId(1L);
        t.setEpisodeNo(1);
        t.setType("IMAGE");
        t.setStatus("PENDING");
        t.setPrompt("JUnit 失败注入任务");
        t.setProvider("mock-gen");
        t.setCreditCost(1);
        t.setRetryCount(0);
        t.setCreatedBy(1L);
        t.setCreatedAt(LocalDateTime.now());
        taskMapper.insert(t);
        return t.getId();
    }

    private List<GenTaskAttempt> attemptsOf(long taskId) {
        return attemptMapper.selectList(Wrappers.<GenTaskAttempt>lambdaQuery()
                .eq(GenTaskAttempt::getTaskId, taskId)
                .orderByAsc(GenTaskAttempt::getAttemptNo));
    }

    @Test
    @DisplayName("错误码四连：AUTH / RATE_LIMIT / TIMEOUT / CONTENT_BLOCKED 映射正确，retryable 与 diagnosis 一致")
    void errorCodeMapping() {
        GenErrorCode[] modes = {
                GenErrorCode.AI_AUTH, GenErrorCode.AI_RATE_LIMIT,
                GenErrorCode.AI_TIMEOUT, GenErrorCode.AI_CONTENT_BLOCKED
        };
        for (GenErrorCode mode : modes) {
            long id = newPendingTask();
            TaskService svc = serviceWith(new FailingGenProvider(mode));
            svc.process(id);

            List<GenTaskAttempt> rows = attemptsOf(id);
            assertThat(rows).hasSize(1);
            GenTaskAttempt a = rows.get(0);
            assertThat(a.getStatus()).isEqualTo("FAILED");
            assertThat(a.getErrorCode()).isEqualTo(mode.name());
            assertThat(a.getAttemptNo()).isEqualTo(1);

            Dtos.DiagnosisVO d = svc.diagnosis(id);
            assertThat(d.errorCode()).isEqualTo(mode.name());
            assertThat(d.retryable()).isEqualTo(mode.retryable());
            assertThat(d.hint()).isEqualTo(mode.hint());
            assertThat(d.lastAttemptNo()).isEqualTo(1);
        }
    }

    @Test
    @DisplayName("留痕不丢：失败→retry→再失败，attempts 两行 attempt_no=1,2；error_msg 只剩最近一次")
    void retryKeepsHistory() {
        long id = newPendingTask();
        FailingGenProvider p = new FailingGenProvider(GenErrorCode.AI_TIMEOUT);
        TaskService svc = serviceWith(p);

        svc.process(id);
        assertThat(attemptsOf(id)).hasSize(1);
        assertThat(taskMapper.selectById(id).getErrorMsg()).isEqualTo(GenErrorCode.AI_TIMEOUT.hint());

        // retry：FAILED→PENDING，retryCount 0→1，不再清空 error_msg
        svc.retry(id);
        GenTask afterRetry = taskMapper.selectById(id);
        assertThat(afterRetry.getStatus()).isEqualTo("PENDING");
        assertThat(afterRetry.getRetryCount()).isEqualTo(1);
        assertThat(afterRetry.getErrorMsg()).isEqualTo(GenErrorCode.AI_TIMEOUT.hint()); // 历史未被 set null

        svc.process(id);
        List<GenTaskAttempt> rows = attemptsOf(id);
        assertThat(rows).hasSize(2);
        assertThat(rows.get(0).getAttemptNo()).isEqualTo(1);
        assertThat(rows.get(1).getAttemptNo()).isEqualTo(2);
        assertThat(rows.get(1).getErrorCode()).isEqualTo(GenErrorCode.AI_TIMEOUT.name());
        assertThat(taskMapper.selectById(id).getStatus()).isEqualTo("FAILED");
    }

    @Test
    @DisplayName("一次尝试一行：同一 task 两个 worker 并发 process，attempt 只有 1 行（CAS + uk_attempt 兜底）")
    void concurrentProcessWritesOneAttempt() throws Exception {
        long id = newPendingTask();
        FailingGenProvider p = new FailingGenProvider(GenErrorCode.AI_RATE_LIMIT);
        TaskService svc = serviceWith(p);

        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        Runnable r = () -> {
            try {
                start.await();
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            svc.process(id);
        };
        pool.submit(r);
        pool.submit(r);
        start.countDown();
        pool.shutdown();
        assertThat(pool.awaitTermination(15, TimeUnit.SECONDS)).isTrue();

        // 只有抢到 CAS PENDING→RUNNING 的那个 worker 记 attempt
        assertThat(attemptsOf(id)).hasSize(1);
        // 显式失败注入器被真正调用恰好一次（另一个 worker 在 CAS 处即返回，没调上游）
        assertThat(p.calls()).isEqualTo(1);
    }

    @Test
    @DisplayName("僵尸回收留痕：RUNNING 11 分钟前的任务被 recoverStale 回收，落 AI_STALE_RECOVERED attempt")
    void recoverStaleWritesAttempt() {
        GenTask t = new GenTask();
        t.setDramaId(1L);
        t.setEpisodeNo(1);
        t.setType("IMAGE");
        t.setStatus("RUNNING");
        t.setPrompt("JUnit 僵尸任务");
        t.setProvider("mock-gen");
        t.setCreditCost(1);
        t.setRetryCount(0);
        t.setCreatedBy(1L);
        t.setCreatedAt(LocalDateTime.now().minusMinutes(11));
        t.setStartedAt(LocalDateTime.now().minusMinutes(11));
        taskMapper.insert(t);

        TaskService svc = serviceWith(new FailingGenProvider(GenErrorCode.AI_AUTH));
        svc.recoverStale();

        GenTask after = taskMapper.selectById(t.getId());
        assertThat(after.getStatus()).isEqualTo("FAILED");
        assertThat(after.getErrorMsg()).isEqualTo(GenErrorCode.AI_STALE_RECOVERED.hint());

        List<GenTaskAttempt> rows = attemptsOf(t.getId());
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).getStatus()).isEqualTo("FAILED");
        assertThat(rows.get(0).getErrorCode()).isEqualTo(GenErrorCode.AI_STALE_RECOVERED.name());
    }

    @Test
    @DisplayName("成功路径：MockGenProvider 出本地占位地址（非外部图床），attempt=SUCCEEDED 带 http_status")
    void mockSuccessIsLocal() {
        long id = newPendingTask();
        TaskService svc = serviceWith(com.mangaflow.ai.gen.MockGenProviderHolder.instance());
        svc.process(id);

        GenTask t = taskMapper.selectById(id);
        assertThat(t.getStatus()).isEqualTo("SUCCESS");
        assertThat(t.getResultUrl()).startsWith("/placeholders/");   // 本地占位，不是 picsum 之类
        assertThat(t.getResultUrl()).doesNotContain("picsum");

        List<GenTaskAttempt> rows = attemptsOf(id);
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).getStatus()).isEqualTo("SUCCEEDED");
        assertThat(rows.get(0).getHttpStatus()).isEqualTo(200);
        assertThat(rows.get(0).getRequestId()).isNotBlank();
    }
}
