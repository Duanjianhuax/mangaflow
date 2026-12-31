package com.mangaflow.ai.gen;

/**
 * 图像/视频生成统一入口。这是 TaskService 唯一认识的生成抽象。
 *
 * 设计取舍：文本（剧本/分镜/prompt）走 ai.LlmClient（经 relaymeter 的 /v1/chat/completions）；
 * 图像走 GenProvider（直连真实图像上游，因为 relaymeter 尚未实现 /v1/images/generations）。
 * 两条链路的拆分见 README「已知边界」。
 *
 * generate 成功返回 GenResult；任何失败都必须抛 GenException（带 GenErrorCode），
 * 这样 TaskService 才能把失败结构化落进 gen_task_attempt，而不是塞自由文本。
 */
public interface GenProvider {

    /** provider 标识，落 attempt.provider，如 openai-compat:doubao-pro-32k / mock-gen */
    String providerName();

    GenResult generate(GenRequest req);
}
