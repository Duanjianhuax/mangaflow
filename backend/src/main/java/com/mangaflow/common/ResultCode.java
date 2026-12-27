package com.mangaflow.common;

import lombok.Getter;

@Getter
public enum ResultCode {

    SUCCESS(0, "ok"),
    PARAM_ERROR(400, "参数不合法"),
    UNAUTHORIZED(401, "未登录或登录已过期"),
    FORBIDDEN(403, "无权限访问该资源"),
    NOT_FOUND(404, "资源不存在"),
    RATE_LIMIT(429, "请求过于频繁，请稍后再试"),
    BIZ_ERROR(500, "服务内部错误"),
    AI_ERROR(502, "AI 服务调用失败");

    private final int code;
    private final String message;

    ResultCode(int code, String message) {
        this.code = code;
        this.message = message;
    }
}
