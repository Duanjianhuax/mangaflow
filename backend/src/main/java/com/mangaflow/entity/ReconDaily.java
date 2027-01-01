package com.mangaflow.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 日终对账：app 侧与网关侧各查一次，差异落这里。一天一行，重复跑覆盖。
 */
@Data
@TableName("recon_daily")
public class ReconDaily {

    @TableId(type = IdType.AUTO)
    private Long id;
    /** 按 Asia/Shanghai 的日 */
    private java.time.LocalDate statDate;
    private Integer appCalls;
    private Long appTokensIn;
    private Long appTokensOut;
    private Integer appCredits;
    private Integer gwCalls;
    private Long gwTokensIn;
    private Long gwTokensOut;
    private BigDecimal gwUsd;
    private Integer callDiff;
    private Long tokenDiff;
    /** OK / DIFF */
    private String status;
    private String note;
    private LocalDateTime createdAt;
}
