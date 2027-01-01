package com.mangaflow.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 积分账本（只 INSERT，永不 update/delete）。余额 = SUM(delta)。
 * kind: GRANT/HOLD/SETTLE/REFUND；唯一键 (user_id, biz_no, kind) 让每一步可重放。
 */
@Data
@TableName("credit_ledger")
public class CreditLedger {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long userId;
    /** GRANT / HOLD / SETTLE / REFUND */
    private String kind;
    /** SCRIPT / IMAGE */
    private String bizType;
    private String bizNo;
    /** HOLD 负、SETTLE 差额(可正可负)、REFUND 正、GRANT 正 */
    private Integer delta;
    private Integer tokensIn;
    private Integer tokensOut;
    /** 1 = token 为估算值 */
    private Integer estimated;
    private BigDecimal usdCost;
    private String note;
    private LocalDateTime createdAt;
}
