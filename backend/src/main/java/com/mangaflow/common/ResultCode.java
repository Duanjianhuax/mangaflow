package com.mangaflow.common;

import lombok.Getter;

@Getter
public enum ResultCode {

    SUCCESS(0, "ok"),
    PARAM_ERROR(400, "参数不合法"),
    UNAUTHORIZED(401, "未登录或登录已过期"),
    /** 积分不足：HOLD 后余额 < 0 */
    CREDIT_INSUFFICIENT(402, "积分不足"),
    FORBIDDEN(403, "无权限访问该资源"),
    NOT_FOUND(404, "资源不存在"),
    /** 缺少 X-Idem-Key */
    IDEM_KEY_REQUIRED(400, "缺少幂等键 X-Idem-Key"),
    /** 同 key 不同请求体 */
    IDEM_KEY_CONFLICT(409, "幂等键冲突：同 key 不同请求"),
    /** 同 key 首次仍在执行 */
    GEN_IN_PROGRESS(409, "相同请求正在生成中，请勿重复提交"),
    RATE_LIMIT(429, "请求过于频繁，请稍后再试"),
    BIZ_ERROR(500, "服务内部错误"),
    /** 仅启动期：credits 相关表缺失 */
    CREDIT_SCHEMA_MISSING(500, "缺少积分相关表，请先执行 db/migrate-b2.sql"),
    AI_ERROR(502, "AI 服务调用失败");

    private final int code;
    private final String message;

    ResultCode(int code, String message) {
        this.code = code;
        this.message = message;
    }
}
