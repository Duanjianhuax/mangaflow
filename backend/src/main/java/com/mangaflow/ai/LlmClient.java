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

    /** 流式调用：每个增量片段回调 onDelta */
    void streamChat(String systemPrompt, String userPrompt, Consumer<String> onDelta);
}
