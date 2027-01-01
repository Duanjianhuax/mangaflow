package com.mangaflow.ai;

/**
 * 一次流式调用的 token 用量。为 null 表示上游未回 usage（需调用方回退估算并打 estimated 标记）。
 */
public record LlmUsage(Integer promptTokens, Integer completionTokens) {

    public boolean present() {
        return promptTokens != null && completionTokens != null;
    }

    public static LlmUsage unknown() {
        return new LlmUsage(null, null);
    }
}
