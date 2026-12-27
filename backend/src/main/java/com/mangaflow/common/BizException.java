package com.mangaflow.common;

import lombok.Getter;

/**
 * 业务异常：可预期、需要向调用方暴露具体原因，统一由 GlobalExceptionHandler 转成 ApiResponse。
 */
@Getter
public class BizException extends RuntimeException {

    private final ResultCode resultCode;

    public BizException(String message) {
        this(ResultCode.BIZ_ERROR, message);
    }

    public BizException(ResultCode resultCode, String message) {
        super(message);
        this.resultCode = resultCode;
    }

    public static BizException notFound(String what) {
        return new BizException(ResultCode.NOT_FOUND, what + "不存在");
    }

    public static BizException forbidden(String message) {
        return new BizException(ResultCode.FORBIDDEN, message);
    }
}
