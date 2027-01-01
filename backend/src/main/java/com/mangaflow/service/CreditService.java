package com.mangaflow.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.mangaflow.common.BizException;
import com.mangaflow.common.ResultCode;
import com.mangaflow.config.AppProperties;
import com.mangaflow.config.CreditProperties;
import com.mangaflow.entity.CreditLedger;
import com.mangaflow.mapper.CreditLedgerMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 积分账本：HOLD / SETTLE / REFUND / GRANT。
 *
 * 铁律：
 * - 余额 = SUM(delta)，永不 update/delete 账本行；写错只能再写一行冲正。
 * - 唯一键 (user_id, biz_no, kind) 让每一步可重放——重放时由 DuplicateKeyException 回答「这步做过」。
 * - 先 HOLD 再外呼；成功 SETTLE（差额结算），失败 REFUND（全额退回）。
 * delta 符号：GRANT 正、HOLD 负、SETTLE 差额(可正可负)、REFUND 正。整个流程净额 = -实际消耗 或 0。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CreditService {

    public static final String KIND_GRANT = "GRANT";
    public static final String KIND_HOLD = "HOLD";
    public static final String KIND_SETTLE = "SETTLE";
    public static final String KIND_REFUND = "REFUND";
    public static final String BIZ_SCRIPT = "SCRIPT";
    public static final String BIZ_ACCOUNT = "ACCOUNT";

    private final CreditLedgerMapper ledgerMapper;
    private final CreditProperties props;
    private final AppProperties appProps;

    /** 余额 = SUM(delta)，无行时为 0 */
    public int balance(Long userId) {
        List<CreditLedger> rows = ledgerMapper.selectList(Wrappers.<CreditLedger>lambdaQuery()
                .eq(CreditLedger::getUserId, userId)
                .select(CreditLedger::getDelta));
        return rows.stream().mapToInt(CreditLedger::getDelta).sum();
    }

    /** 今日（Asia/Shanghai）消耗与调用次数 */
    public TodayUsage todayUsage(Long userId) {
        LocalDate today = LocalDate.now();
        LocalDateTime from = today.atStartOfDay();
        LocalDateTime to = today.plusDays(1).atStartOfDay();
        List<CreditLedger> rows = ledgerMapper.selectList(Wrappers.<CreditLedger>lambdaQuery()
                .eq(CreditLedger::getUserId, userId)
                .eq(CreditLedger::getBizType, BIZ_SCRIPT)
                .in(CreditLedger::getKind, KIND_HOLD, KIND_SETTLE)
                .ge(CreditLedger::getCreatedAt, from)
                .lt(CreditLedger::getCreatedAt, to));
        int spent = -rows.stream().mapToInt(CreditLedger::getDelta).sum();
        Set<String> bizNos = new HashSet<>();
        for (CreditLedger r : rows) {
            bizNos.add(r.getBizNo());
        }
        return new TodayUsage(spent, bizNos.size());
    }

    public record TodayUsage(int spent, int calls) {
    }

    /** 某笔 bizNo 的净消耗 = -(SUM(delta of SCRIPT 记账))；失败笔为 0，成功笔为实际值 */
    public int netSpent(Long userId, String bizNo) {
        List<CreditLedger> rows = ledgerMapper.selectList(Wrappers.<CreditLedger>lambdaQuery()
                .eq(CreditLedger::getUserId, userId)
                .eq(CreditLedger::getBizNo, bizNo)
                .select(CreditLedger::getDelta));
        return -rows.stream().mapToInt(CreditLedger::getDelta).sum();
    }

    /** 注册赠分：GRANT +amount，biz_no 固定为该用户唯一标识（重复注册已由注册接口挡住） */
    public void grant(Long userId, int amount, String bizNo, String note) {
        insert(userId, KIND_GRANT, BIZ_ACCOUNT, bizNo, amount, 0, 0, 0, BigDecimal.ZERO, note);
    }

    /** 幂等补发：仅当该用户没有任何 GRANT 行时才赠分（用于 B 期上线前已存在的老账号） */
    public void grantIfAbsent(Long userId, int amount, String bizNo, String note) {
        Long cnt = ledgerMapper.selectCount(Wrappers.<CreditLedger>lambdaQuery()
                .eq(CreditLedger::getUserId, userId)
                .eq(CreditLedger::getKind, KIND_GRANT));
        if (cnt == null || cnt == 0) {
            grant(userId, amount, bizNo, note);
        }
    }

    /** 预估 HOLD 额：ceil((estIn + maxTokens) / 1000 * rateOutput)，保守按输出价估 */
    public int computeHold(int estInTokens) {
        int maxTokens = appProps.getScript().getMaxTokens();
        double raw = (estInTokens + maxTokens) / 1000.0 * props.getRateOutputPer1k();
        return Math.max(props.getMinCharge(), (int) Math.ceil(raw));
    }

    /** 实际消耗积分：ceil(in*rateIn/1000 + out*rateOut/1000)，不少于 minCharge */
    public int computeActual(int tokensIn, int tokensOut) {
        double raw = tokensIn / 1000.0 * props.getRateInputPer1k()
                + tokensOut / 1000.0 * props.getRateOutputPer1k();
        return Math.max(props.getMinCharge(), (int) Math.ceil(raw));
    }

    /**
     * 预扣：余额不足直接 402（不写账，避免留下无闭合的 HOLD 孤儿行）；否则写负 delta。
     * 必须在调用模型之前完成。
     */
    public void hold(Long userId, String bizNo, int holdAmount) {
        int bal = balance(userId);
        if (bal < holdAmount) {
            throw new BizException(ResultCode.CREDIT_INSUFFICIENT,
                    "积分不足：本次预扣需 " + holdAmount + "，当前 " + bal);
        }
        insert(userId, KIND_HOLD, BIZ_SCRIPT, bizNo, -holdAmount,
                0, 0, 0, BigDecimal.ZERO, "hold for script gen");
    }

    /**
     * 结算：delta = holdAmount - actual（正=退差额，负=补扣）；同时记录真实 token 用量。
     * 结算必须发生在 done 帧发出之前。
     */
    public void settle(Long userId, String bizNo, int holdAmount, int actual,
                       int tokensIn, int tokensOut, boolean estimated, BigDecimal usdCost, String note) {
        int delta = holdAmount - actual;
        insert(userId, KIND_SETTLE, BIZ_SCRIPT, bizNo, delta,
                tokensIn, tokensOut, estimated ? 1 : 0, usdCost, note);
    }

    /** 全额退回 HOLD 的绝对值（只在「一个 token 都没产出就失败」时用） */
    public void refund(Long userId, String bizNo, int holdAmount, String note) {
        insert(userId, KIND_REFUND, BIZ_SCRIPT, bizNo, holdAmount,
                0, 0, 0, BigDecimal.ZERO, note);
    }

    private void insert(Long userId, String kind, String bizType, String bizNo, int delta,
                        int tokensIn, int tokensOut, int estimated, BigDecimal usdCost, String note) {
        CreditLedger row = new CreditLedger();
        row.setUserId(userId);
        row.setKind(kind);
        row.setBizType(bizType);
        row.setBizNo(bizNo);
        row.setDelta(delta);
        row.setTokensIn(tokensIn);
        row.setTokensOut(tokensOut);
        row.setEstimated(estimated);
        row.setUsdCost(usdCost == null ? BigDecimal.ZERO : usdCost);
        row.setNote(note);
        row.setCreatedAt(LocalDateTime.now());
        try {
            ledgerMapper.insert(row);
        } catch (DuplicateKeyException e) {
            // 这一步之前做过了（重放）：由唯一键回答，不再重复计入
            log.info("credit step already exists, skip: user={} bizNo={} kind={}", userId, bizNo, kind);
        }
    }
}
