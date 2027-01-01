package com.mangaflow.controller;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.mangaflow.common.ApiResponse;
import com.mangaflow.common.PageResult;
import com.mangaflow.dto.Dtos;
import com.mangaflow.entity.CreditLedger;
import com.mangaflow.mapper.CreditLedgerMapper;
import com.mangaflow.security.LoginUser;
import com.mangaflow.security.UserContext;
import com.mangaflow.service.CreditService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.format.DateTimeFormatter;

@Tag(name = "积分")
@RestController
@RequestMapping("/api/v1/credits")
@RequiredArgsConstructor
public class CreditController {

    private static final DateTimeFormatter DTF = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final CreditService creditService;
    private final CreditLedgerMapper ledgerMapper;

    @Operation(summary = "余额 = SUM(delta)，含今日消耗与调用次数（Asia/Shanghai）")
    @GetMapping("/balance")
    public ApiResponse<Dtos.CreditBalanceVO> balance() {
        LoginUser user = UserContext.require();
        int balance = creditService.balance(user.getId());
        CreditService.TodayUsage today = creditService.todayUsage(user.getId());
        return ApiResponse.ok(new Dtos.CreditBalanceVO(balance, today.spent(), today.calls()));
    }

    @Operation(summary = "账本分页（字段与表同名，只读）")
    @GetMapping("/ledger")
    public ApiResponse<PageResult<Dtos.CreditLedgerVO>> ledger(@RequestParam(defaultValue = "1") long page,
                                                               @RequestParam(defaultValue = "20") long size) {
        LoginUser user = UserContext.require();
        Page<CreditLedger> p = ledgerMapper.selectPage(new Page<>(page, Math.min(size, 200)),
                Wrappers.<CreditLedger>lambdaQuery()
                        .eq(CreditLedger::getUserId, user.getId())
                        .orderByDesc(CreditLedger::getId));
        return ApiResponse.ok(PageResult.of(p, this::toVO));
    }

    private Dtos.CreditLedgerVO toVO(CreditLedger r) {
        return new Dtos.CreditLedgerVO(r.getId(), r.getKind(), r.getBizType(), r.getBizNo(), r.getDelta(),
                r.getTokensIn(), r.getTokensOut(), r.getEstimated() != null && r.getEstimated() == 1,
                r.getUsdCost(), r.getNote(),
                r.getCreatedAt() == null ? null : r.getCreatedAt().format(DTF));
    }
}
