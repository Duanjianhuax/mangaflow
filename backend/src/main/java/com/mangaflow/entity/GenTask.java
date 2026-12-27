package com.mangaflow.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("gen_task")
public class GenTask {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long dramaId;
    private Integer episodeNo;
    /** IMAGE / VIDEO */
    private String type;
    /** PENDING / RUNNING / SUCCESS / FAILED / CANCELLED */
    private String status;
    private String prompt;
    private String paramsJson;
    private String resultUrl;
    private String provider;
    private String errorMsg;
    private Integer creditCost;
    private Integer retryCount;
    private Long createdBy;
    private LocalDateTime createdAt;
    /** 开始执行时间：用于超时回收僵尸任务 */
    private LocalDateTime startedAt;
    private LocalDateTime finishedAt;
}
