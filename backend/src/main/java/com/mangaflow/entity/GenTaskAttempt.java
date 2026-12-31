package com.mangaflow.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 一次生成尝试。只 INSERT，成功后回填 finished_at / status / 结果字段一次，从不 UPDATE 语义字段以外的东西。
 * 与 gen_task 是 1:N：一个任务每被 poll 执行一次就落一行（attempt_no = 该次尝试序号）。
 */
@Data
@TableName("gen_task_attempt")
public class GenTaskAttempt {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long taskId;
    /** 从 1 开始，与 gen_task.retry_count 对齐 */
    private Integer attemptNo;
    /** 实际调用的 provider 标识，如 openai-compat:doubao-pro-32k */
    private String provider;
    /** 上游/网关 request id，透传即存 */
    private String requestId;
    /** RUNNING / SUCCEEDED / FAILED */
    private String status;
    /** 错误码字典里的一个；成功为 null */
    private String errorCode;
    /** 上游 HTTP 状态，超时无状态则为 null */
    private Integer httpStatus;
    private Integer latencyMs;
    /** 截断后的原始报错 */
    private String errorDetail;
    private LocalDateTime startedAt;
    private LocalDateTime finishedAt;
}
