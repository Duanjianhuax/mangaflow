package com.mangaflow.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@TableName("ad_campaign")
public class AdCampaign {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long dramaId;
    private String name;
    /** 抖音 / 快手 / 微信小程序 / 番茄 */
    private String platform;
    private BigDecimal budget;
    /** ON / PAUSED / ENDED */
    private String status;
    private LocalDateTime createdAt;
}
