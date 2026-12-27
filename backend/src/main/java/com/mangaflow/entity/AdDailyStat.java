package com.mangaflow.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 投流日报：每个计划、每天、每平台一条，是 ROI 看板的唯一事实来源。
 */
@Data
@TableName("ad_daily_stat")
public class AdDailyStat {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long campaignId;
    private Long dramaId;
    private LocalDate statDate;
    private String platform;
    private BigDecimal spend;
    private BigDecimal revenue;
    private Long impressions;
    private Long clicks;
    private Long conversions;
    private BigDecimal completeRate;
}
