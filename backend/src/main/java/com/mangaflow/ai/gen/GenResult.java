package com.mangaflow.ai.gen;

/**
 * 一次成功生成的结果。resultUrl 来自上游返回值（不许是本地占位图床）；
 * providerName 用于 attempt.provider；requestId / httpStatus / latencyMs 一并留痕。
 */
public record GenResult(String resultUrl, String providerName, String requestId, Integer httpStatus, int latencyMs) {
}
