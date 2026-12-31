package com.mangaflow.ai.gen;

/**
 * 生成失败错误码字典（定死 8 个）。
 * httpClass 是「归类到 HTTP」的语义分组（用于排障与文档），hint 是给用户看的一句话，
 * retryable 决定前端是否显示「可重试」以及 diagnosis 的返回值。不许再自创第 9 个。
 */
public enum GenErrorCode {

    AI_AUTH(502, false, "模型服务鉴权失败，检查密钥或网关配置"),
    AI_RATE_LIMIT(502, true, "上游限流，稍后自动重试或手动重试"),
    AI_TIMEOUT(504, true, "上游超时，可重试"),
    AI_UPSTREAM_4XX(502, false, "请求被上游拒绝，检查 prompt 或参数"),
    AI_UPSTREAM_5XX(502, true, "上游故障，可重试"),
    AI_CONTENT_BLOCKED(502, false, "内容被审核拦截，改 prompt 再来"),
    AI_QUOTA_EXCEEDED(402, false, "额度不足"),
    AI_STALE_RECOVERED(504, true, "执行中断已回收，可重试");

    private final int httpClass;
    private final boolean retryable;
    private final String hint;

    GenErrorCode(int httpClass, boolean retryable, String hint) {
        this.httpClass = httpClass;
        this.retryable = retryable;
        this.hint = hint;
    }

    public int httpClass() {
        return httpClass;
    }

    public boolean retryable() {
        return retryable;
    }

    public String hint() {
        return hint;
    }
}
