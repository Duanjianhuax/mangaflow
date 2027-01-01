package com.mangaflow.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 积分计费常量（全部走配置，不写死在代码里）。
 * 计价口径：HOLD 预估 = ceil((estIn + maxTokens) / 1000 * rateOutput)；
 * SETTLE 实际 = ceil((tokensIn + tokensOut) / 1000 * 混合价)，再与 HOLD 差额结算，但不少于 min-charge。
 */
@Data
@Component
@ConfigurationProperties(prefix = "app.credit")
public class CreditProperties {

    /** 每 1k 输入 token 折算的积分 */
    private int rateInputPer1k = 2;
    /** 每 1k 输出 token 折算的积分（预扣按此估算，取保守） */
    private int rateOutputPer1k = 6;
    /** 注册赠送积分 */
    private int grantOnRegister = 1000;
    /** 单次生成最少扣费（避免极短输出退成负数/零） */
    private int minCharge = 1;
}
