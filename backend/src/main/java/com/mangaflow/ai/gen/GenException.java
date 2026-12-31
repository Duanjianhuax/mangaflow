package com.mangaflow.ai.gen;

/**
 * 生成链路的结构化异常：一个错误码 + 有则记之的上游 HTTP 状态 + 截断后的原始报错。
 * provider 实现抛出它，TaskService 据此把 attempt 落成一行 FAILED，而不是把自由文本塞进 gen_task.error_msg。
 */
public class GenException extends RuntimeException {

    private final GenErrorCode code;
    private final Integer httpStatus;

    public GenException(GenErrorCode code, Integer httpStatus, String detail) {
        super(detail);
        this.code = code;
        this.httpStatus = httpStatus;
    }

    public GenException(GenErrorCode code, Integer httpStatus, String detail, Throwable cause) {
        super(detail, cause);
        this.code = code;
        this.httpStatus = httpStatus;
    }

    public GenErrorCode code() {
        return code;
    }

    public Integer httpStatus() {
        return httpStatus;
    }
}
