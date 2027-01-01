package com.mangaflow.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 幂等键：作用范围 = 一次「生成 + 扣费」的完整动作。
 * 步进由 DB 状态回答（RUNNING / DONE / FAILED），不靠应用内存。
 */
@Data
@TableName("gen_idempotency")
public class GenIdempotency {

    @TableId
    private String idemKey;
    /** SCRIPT_GENERATE */
    private String scope;
    private String reqSha256;
    /** RUNNING / DONE / FAILED */
    private String state;
    private String bizNo;
    private Long versionId;
    private Integer httpStatus;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
