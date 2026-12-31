package com.mangaflow.ai.gen;

/**
 * 把上游的 HTTP 状态 + 响应体归一到 8 个错误码之一。
 * 这是唯一决定「一次失败算哪种错误」的地方；provider 实现只负责把原始状态和 body 递进来，
 * 保证错误码语义集中、可测、可回归。
 */
public final class AiErrorMapper {

    private AiErrorMapper() {
    }

    /**
     * @param httpStatus 上游 HTTP 状态；<0 表示没有拿到状态（连接/读取超时、连接被拒等）
     * @param body       上游响应体（可为空）；用于识别 200 但内容被审核拦截的情况
     */
    public static GenErrorCode map(int httpStatus, String body) {
        if (httpStatus < 0) {
            return GenErrorCode.AI_TIMEOUT;
        }
        if (httpStatus == 401 || httpStatus == 403) {
            return GenErrorCode.AI_AUTH;
        }
        if (httpStatus == 429) {
            return GenErrorCode.AI_RATE_LIMIT;
        }
        if (httpStatus == 402) {
            return GenErrorCode.AI_QUOTA_EXCEEDED;
        }
        if (httpStatus >= 500) {
            return GenErrorCode.AI_UPSTREAM_5XX;
        }
        if (httpStatus >= 400) {
            return GenErrorCode.AI_UPSTREAM_4XX;
        }
        // 2xx：内容为空或带审核拦截标记，视为内容被拦截
        if (body == null || body.isBlank() || looksBlocked(body)) {
            return GenErrorCode.AI_CONTENT_BLOCKED;
        }
        return null;
    }

    private static boolean looksBlocked(String body) {
        String b = body.toLowerCase();
        return b.contains("content_filter")
                || b.contains("content policy")
                || b.contains("\"blocked\"")
                || b.contains("safety")
                || b.contains("审核");
    }
}
