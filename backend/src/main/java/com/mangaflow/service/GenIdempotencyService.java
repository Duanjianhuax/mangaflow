package com.mangaflow.service;

import com.mangaflow.common.BizException;
import com.mangaflow.common.ResultCode;
import com.mangaflow.entity.GenIdempotency;
import com.mangaflow.mapper.GenIdempotencyMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.UUID;

/**
 * 幂等键：作用范围 = 一次「生成 + 扣费」的完整动作，由 DB 状态回答，不靠应用内存。
 *
 * 同一 X-Idem-Key 第二次到达：
 * - 首次 DONE   → 不重跑模型，回放首次的 versionId / bizNo（调用方据此发 done 帧并 complete）
 * - 首次 RUNNING → 409 GEN_IN_PROGRESS，不发流
 * - 首次 FAILED  → 允许重试：置回 RUNNING 并分配新 bizNo（旧 bizNo 的 HOLD 已被 REFUND 冲平，不会重复扣）
 * - 请求体摘要不同 → 409 IDEM_KEY_CONFLICT
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class GenIdempotencyService {

    public static final String SCOPE_SCRIPT = "SCRIPT_GENERATE";
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyyMMdd");

    private final GenIdempotencyMapper mapper;

    /** 领取结果：NEW 携带本次可用 bizNo；REPLAY_DONE 携带首次 versionId/bizNo；RUNNING/CONFLICT 由调用方转 409 */
    public record Claim(String action, String bizNo, Long versionId) {
        public boolean isNew() {
            return "NEW".equals(action);
        }
    }

    public Claim claim(String idemKey, String reqSha256) {
        GenIdempotency row = mapper.selectById(idemKey);
        if (row == null) {
            String bizNo = newBizNo();
            GenIdempotency fresh = new GenIdempotency();
            fresh.setIdemKey(idemKey);
            fresh.setScope(SCOPE_SCRIPT);
            fresh.setReqSha256(reqSha256);
            fresh.setState("RUNNING");
            fresh.setBizNo(bizNo);
            fresh.setCreatedAt(LocalDateTime.now());
            fresh.setUpdatedAt(LocalDateTime.now());
            try {
                mapper.insert(fresh);
                return new Claim("NEW", bizNo, null);
            } catch (DuplicateKeyException race) {
                // 并发同 key：另一个请求刚插入，重读后按既有状态处理
                row = mapper.selectById(idemKey);
            }
        }
        if (!row.getReqSha256().equals(reqSha256)) {
            return new Claim("CONFLICT", null, null);
        }
        switch (row.getState()) {
            case "DONE":
                return new Claim("REPLAY_DONE", row.getBizNo(), row.getVersionId());
            case "RUNNING":
                return new Claim("RUNNING", row.getBizNo(), null);
            case "FAILED":
            default:
                // 允许重试：换新 bizNo，HOLD 会被重新预扣（旧 bizNo 已 REFUND 冲平）
                String bizNo = newBizNo();
                row.setState("RUNNING");
                row.setBizNo(bizNo);
                row.setVersionId(null);
                row.setHttpStatus(null);
                row.setUpdatedAt(LocalDateTime.now());
                mapper.updateById(row);
                return new Claim("NEW", bizNo, null);
        }
    }

    public void markDone(String idemKey, String bizNo, Long versionId) {
        update(idemKey, "DONE", bizNo, versionId, 200);
    }

    public void markFailed(String idemKey, int httpStatus) {
        update(idemKey, "FAILED", null, null, httpStatus);
    }

    private void update(String idemKey, String state, String bizNo, Long versionId, int httpStatus) {
        GenIdempotency row = mapper.selectById(idemKey);
        if (row == null) {
            return;
        }
        row.setState(state);
        if (bizNo != null) {
            row.setBizNo(bizNo);
        }
        row.setVersionId(versionId);
        row.setHttpStatus(httpStatus);
        row.setUpdatedAt(LocalDateTime.now());
        mapper.updateById(row);
    }

    /**
     * biz_no 格式：SG + yyyyMMdd + 6 位（由 UUID 派生，自己实现，不引第三方雪花）。
     * bizNo 每次尝试新分配并落 gen_idempotency，回放时从库读取，不做确定性推导——
     * 这样 FAILED 重试能拿到新 bizNo，旧 bizNo 的账已闭合，不会撞唯一键。
     */
    static String newBizNo() {
        String hex = UUID.randomUUID().toString().replace("-", "");
        String seq = hex.substring(0, 6).toUpperCase();
        return "SG" + LocalDate.now().format(DAY) + seq;
    }

    public static BizException conflict() {
        return new BizException(ResultCode.IDEM_KEY_CONFLICT, "幂等键冲突：相同 key 但请求体不同");
    }

    public static BizException inProgress() {
        return new BizException(ResultCode.GEN_IN_PROGRESS, "相同请求正在生成中，请勿重复提交");
    }
}
