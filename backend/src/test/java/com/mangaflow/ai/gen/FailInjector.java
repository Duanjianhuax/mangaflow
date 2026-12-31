package com.mangaflow.ai.gen;

import lombok.RequiredArgsConstructor;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * 测试专用的失败注入器：按构造参数抛出指定错误码，禁止用 ThreadLocalRandom 决定成败。
 * 由 {@link FailingGenProvider} 装配进测试 profile；生产代码不会注册它。
 *
 * 设计：每次 generate 都递增计数，requests 用来断言「打了几次上游」；
 * 线程安全（并发用例会同时打），保证 attempt 只能落一行的验收可复现。
 */
@RequiredArgsConstructor
class FailInjector {

    private final GenErrorCode mode;
    private final Integer httpStatusForMode;
    private final AtomicInteger calls = new AtomicInteger();

    int calls() {
        return calls.get();
    }

    void hit(GenRequest req) {
        calls.incrementAndGet();
        throw new GenException(mode, httpStatusForMode, "injected " + mode + " for task " + req.taskId());
    }

    static Integer defaultStatus(GenErrorCode mode) {
        return switch (mode) {
            case AI_AUTH -> 401;
            case AI_RATE_LIMIT -> 429;
            case AI_TIMEOUT -> null;
            case AI_UPSTREAM_4XX -> 400;
            case AI_UPSTREAM_5XX -> 500;
            case AI_CONTENT_BLOCKED -> 200;
            case AI_QUOTA_EXCEEDED -> 402;
            case AI_STALE_RECOVERED -> null;
        };
    }
}
