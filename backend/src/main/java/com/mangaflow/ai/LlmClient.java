package com.mangaflow.ai;

import java.util.function.Consumer;

/**
 * 大模型统一入口。
 * 设计要点：业务层只依赖这个接口，切换豆包 / DeepSeek / GPT / 本地模型只改配置，不动业务代码。
 */
public interface LlmClient {

    String providerName();

    /** 同步调用，返回完整文本 */
    String chat(String systemPrompt, String userPrompt);

    /**
     * 流式调用：每个增量片段回调 onDelta。
     * 返回本次调用的 token 用量；上游未回 usage 时返回 {@link LlmUsage#unknown()}（present()==false），
     * 调用方须回退估算并打 estimated 标记。
     */
    LlmUsage streamChat(String systemPrompt, String userPrompt, Consumer<String> onDelta);
}
