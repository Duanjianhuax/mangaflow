package com.mangaflow.entity;

import lombok.Data;

import java.math.BigDecimal;

/** 按平台聚合结果（渠道对比用）。 */
@Data
public class PlatformAgg {
    private String platform;
    private BigDecimal spend;
    private BigDecimal revenue;
    private Long impressions;
    private Long clicks;
    private Long conversions;
}
