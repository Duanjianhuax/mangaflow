package com.mangaflow.service;

import com.mangaflow.common.BizException;
import com.mangaflow.common.ResultCode;
import com.mangaflow.entity.GenIdempotency;
import com.mangaflow.mapper.GenIdempotencyMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 幂等键状态机（H2，不打真上游/网关）：NEW → RUNNING → DONE 回放 / 冲突 / FAILED 可重试。 */
@SpringBootTest
@ActiveProfiles("test")
class GenIdempotencyServiceTest {

    @Autowired private GenIdempotencyService svc;
    @Autowired private GenIdempotencyMapper mapper;

    private String key() {
        return "idem-" + UUID.randomUUID();
    }

    @Test
    @DisplayName("首次 NEW：分配 biz_no（SG+yyyyMMdd+6位），落 state=RUNNING")
    void firstClaimIsNew() {
        String k = key();
        GenIdempotencyService.Claim c = svc.claim(k, "sha-1");
        assertThat(c.isNew()).isTrue();
        assertThat(c.bizNo()).matches("SG\\d{8}[0-9A-F]{6}");
        GenIdempotency row = mapper.selectById(k);
        assertThat(row.getState()).isEqualTo("RUNNING");
        assertThat(row.getBizNo()).isEqualTo(c.bizNo());
    }

    @Test
    @DisplayName("同 key 同请求体、仍在跑 → RUNNING（调用方转 409 GEN_IN_PROGRESS）")
    void secondClaimWhileRunning() {
        String k = key();
        svc.claim(k, "sha-1");
        GenIdempotencyService.Claim c2 = svc.claim(k, "sha-1");
        assertThat(c2.action()).isEqualTo("RUNNING");
        assertThatThrownBy(() -> { throw GenIdempotencyService.inProgress(); })
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getResultCode()).isEqualTo(ResultCode.GEN_IN_PROGRESS));
    }

    @Test
    @DisplayName("首次 DONE 后同名重放 → REPLAY_DONE 带 versionId（不重跑模型、不重复扣）")
    void replayAfterDone() {
        String k = key();
        GenIdempotencyService.Claim c = svc.claim(k, "sha-1");
        svc.markDone(k, c.bizNo(), 4242L);
        GenIdempotencyService.Claim re = svc.claim(k, "sha-1");
        assertThat(re.action()).isEqualTo("REPLAY_DONE");
        assertThat(re.versionId()).isEqualTo(4242L);
        assertThat(re.bizNo()).isEqualTo(c.bizNo());
    }

    @Test
    @DisplayName("同 key 不同请求体 → CONFLICT（转 409 IDEM_KEY_CONFLICT）")
    void conflictOnDifferentBody() {
        String k = key();
        svc.claim(k, "sha-1");
        GenIdempotencyService.Claim c = svc.claim(k, "sha-different");
        assertThat(c.action()).isEqualTo("CONFLICT");
        assertThatThrownBy(() -> { throw GenIdempotencyService.conflict(); })
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getResultCode()).isEqualTo(ResultCode.IDEM_KEY_CONFLICT));
    }

    @Test
    @DisplayName("首次 FAILED → 允许重试：换新 biz_no，state 回 RUNNING")
    void retryAfterFailed() {
        String k = key();
        GenIdempotencyService.Claim c1 = svc.claim(k, "sha-1");
        svc.markFailed(k, 429);
        GenIdempotencyService.Claim c2 = svc.claim(k, "sha-1");
        assertThat(c2.isNew()).isTrue();
        assertThat(c2.bizNo()).isNotEqualTo(c1.bizNo());
        assertThat(mapper.selectById(k).getState()).isEqualTo("RUNNING");
    }
}
