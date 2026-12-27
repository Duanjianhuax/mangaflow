package com.mangaflow.common;

import lombok.Data;

/**
 * 统一响应体。code=0 表示成功，其余为业务错误码。
 */
@Data
public class ApiResponse<T> {

    private int code;
    private String message;
    private T data;
    private long timestamp = System.currentTimeMillis();

    public static <T> ApiResponse<T> ok(T data) {
        ApiResponse<T> r = new ApiResponse<>();
        r.code = ResultCode.SUCCESS.getCode();
        r.message = "ok";
        r.data = data;
        return r;
    }

    public static <T> ApiResponse<T> ok() {
        return ok(null);
    }

    public static <T> ApiResponse<T> error(ResultCode resultCode, String message) {
        ApiResponse<T> r = new ApiResponse<>();
        r.code = resultCode.getCode();
        r.message = message == null ? resultCode.getMessage() : message;
        return r;
    }
}
