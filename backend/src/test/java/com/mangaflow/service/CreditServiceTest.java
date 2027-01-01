package com.mangaflow.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.mangaflow.common.BizException;
import com.mangaflow.common.ResultCode;
import com.mangaflow.config.CreditProperties;
import com.mangaflow.entity.CreditLedger;
import com.mangaflow.mapper.CreditLedgerMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 账本不变式（H2，不打真上游/网关）：
 * 余额=SUM(delta)；先 HOLD 后结算；余额不足 402 且不留孤儿 HOLD；REFUND 后净额 0；重放不重复计入。
 */
@SpringBootTest
@ActiveProfiles("test")
class CreditServiceTest {

    @Autowired private CreditService creditService;
    @Autowired private CreditLedgerMapper ledgerMapper;
    @Autowired private CreditProperties props;

    private long freshUser() {
        // 用一个不存在的用户 id 区间，避免与种子用户 1/2/3 冲突
        return Math.abs(UUID.randomUUID().getMostSignificantBits() % 1_000_000) + 100_000L;
    }

    private List<CreditLedger> rows(long userId, String bizNo) {
        return ledgerMapper.selectList(Wrappers.<CreditLedger>lambdaQuery()
                .eq(CreditLedger::getUserId, userId)
                .eq(CreditLedger::getBizNo, bizNo));
    }

    @Test
    @DisplayName("GRANT：赠分后余额 = SUM(delta) = 1000（SQL-1 语义）")
    void grantThenBalance() {
        long uid = freshUser();
        creditService.grant(uid, props.getGrantOnRegister(), "REG-" + uid, "注册赠送");
        assertThat(creditService.balance(uid)).isEqualTo(props.getGrantOnRegister());
        List<CreditLedger> grants = ledgerMapper.selectList(Wrappers.<CreditLedger>lambdaQuery()
                .eq(CreditLedger::getUserId, uid).eq(CreditLedger::getKind, "GRANT"));
        assertThat(grants).hasSize(1);
        assertThat(grants.get(0).getDelta()).isEqualTo(props.getGrantOnRegister());
    }

    @Test
    @DisplayName("三步法：HOLD(负) + SETTLE(差额) → 净额 = -实际，且恰两行（SQL-2 语义）")
    void holdThenSettleNetEqualsActual() {
        long uid = freshUser();
        creditService.grant(uid, props.getGrantOnRegister(), "REG-" + uid, "seed");
        String bizNo = "SG-TEST-" + UUID.randomUUID();

        int estIn = 500;
        int hold = creditService.computeHold(estIn);
        creditService.hold(uid, bizNo, hold);
        int tokensIn = 480;
        int tokensOut = 1200;
        int actual = creditService.computeActual(tokensIn, tokensOut);
        creditService.settle(uid, bizNo, hold, actual, tokensIn, tokensOut, false, java.math.BigDecimal.ZERO, null);

        List<CreditLedger> r = rows(uid, bizNo);
        assertThat(r).extracting(CreditLedger::getKind).containsExactlyInAnyOrder("HOLD", "SETTLE");
        int net = r.stream().mapToInt(CreditLedger::getDelta).sum();
        assertThat(net).isEqualTo(-actual);
        // SETTLE 行回带真实 token 用量与 estimated=0
        CreditLedger settle = r.stream().filter(x -> "SETTLE".equals(x.getKind())).findFirst().orElseThrow();
        assertThat(settle.getTokensIn()).isEqualTo(tokensIn);
        assertThat(settle.getTokensOut()).isEqualTo(tokensOut);
        assertThat(settle.getEstimated()).isEqualTo(0);
    }

    @Test
    @DisplayName("余额不足：402 且不写 HOLD（不留孤儿），不调用模型由上层保证")
    void insufficientThrowsNoLedgerRow() {
        long uid = freshUser();
        creditService.grant(uid, 10, "REG-" + uid, "small");
        String bizNo = "SG-FAIL-" + UUID.randomUUID();
        assertThatThrownBy(() -> creditService.hold(uid, bizNo, 999))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getResultCode())
                        .isEqualTo(ResultCode.CREDIT_INSUFFICIENT));
        // 关键：余额不足时一行都不写，避免 HOLD 无闭合
        assertThat(rows(uid, bizNo)).isEmpty();
        assertThat(creditService.balance(uid)).isEqualTo(10);
    }

    @Test
    @DisplayName("失败全额退：HOLD + REFUND → 净额 0，refunds=1（SQL-4 语义）")
    void refundMakesNetZero() {
        long uid = freshUser();
        creditService.grant(uid, props.getGrantOnRegister(), "REG-" + uid, "seed");
        String bizNo = "SG-REFUND-" + UUID.randomUUID();
        int hold = creditService.computeHold(300);
        creditService.hold(uid, bizNo, hold);
        creditService.refund(uid, bizNo, hold, "upstream 429");

        List<CreditLedger> r = rows(uid, bizNo);
        int net = r.stream().mapToInt(CreditLedger::getDelta).sum();
        long refunds = r.stream().filter(x -> "REFUND".equals(x.getKind())).count();
        assertThat(net).isZero();
        assertThat(refunds).isEqualTo(1L);
        // 余额回到赠分原点
        assertThat(creditService.balance(uid)).isEqualTo(props.getGrantOnRegister());
    }

    @Test
    @DisplayName("无孤儿：每笔 SCRIPT bizNo 恰有 1 HOLD 且 1 收口（SETTLE/REFUND）（SQL-5 语义）")
    void noOrphanBizNo() {
        long uid = freshUser();
        creditService.grant(uid, props.getGrantOnRegister(), "REG-" + uid, "seed");
        // 一笔成功
        String ok = "SG-OK-" + UUID.randomUUID();
        int h1 = creditService.computeHold(200);
        creditService.hold(uid, ok, h1);
        creditService.settle(uid, ok, h1, creditService.computeActual(200, 100), 200, 100, false, java.math.BigDecimal.ZERO, null);
        // 一笔失败
        String fail = "SG-NO-" + UUID.randomUUID();
        int h2 = creditService.computeHold(200);
        creditService.hold(uid, fail, h2);
        creditService.refund(uid, fail, h2, "err");

        for (String bizNo : List.of(ok, fail)) {
            List<CreditLedger> r = rows(uid, bizNo);
            long holds = r.stream().filter(x -> "HOLD".equals(x.getKind())).count();
            long closes = r.stream().filter(x -> "SETTLE".equals(x.getKind()) || "REFUND".equals(x.getKind())).count();
            assertThat(holds).as("HOLD of " + bizNo).isEqualTo(1L);
            assertThat(closes).as("closes of " + bizNo).isEqualTo(1L);
        }
    }

    @Test
    @DisplayName("重放：重复写同一 (user,bizNo,kind) 不重复计入（唯一键兜底）")
    void replayDoesNotDoubleCount() {
        long uid = freshUser();
        creditService.grant(uid, props.getGrantOnRegister(), "REG-" + uid, "seed");
        String bizNo = "SG-DUP-" + UUID.randomUUID();
        int hold = creditService.computeHold(100);
        creditService.hold(uid, bizNo, hold);
        creditService.hold(uid, bizNo, hold); // 重放同一步
        assertThat(rows(uid, bizNo)).hasSize(1);
        assertThat(creditService.balance(uid)).isEqualTo(props.getGrantOnRegister() - hold);
    }
}
