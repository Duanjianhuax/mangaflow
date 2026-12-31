package com.mangaflow.ai.gen;

/**
 * 一次图像/视频生成的入参。只放 TaskService 手里有的东西，不泄漏任何 HTTP 细节。
 */
public record GenRequest(long taskId, String type, String prompt, String paramsJson) {
}
