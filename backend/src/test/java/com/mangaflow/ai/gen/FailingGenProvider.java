package com.mangaflow.ai.gen;

/**
 * 测试专用：按构造参数稳定失败，用于验证错误码映射与 diagnosis / attempt 留痕。
 * 这里给的错误是显式注入的 —— 不是掷骰子，也不是 sleep 模拟。生产 profile 不注册它。
 *
 * 注意它在测试包下、被 {@link FailingGenProviderConfig} 以 @Bean 注入，覆盖默认 provider，
 * 这样 TaskService 只认 GenProvider 抽象、不认具体实现（不违反「业务层不出现具体类名」）。
 */
public class FailingGenProvider implements GenProvider {

    private final FailInjector injector;
    private final GenErrorCode mode;

    public FailingGenProvider(GenErrorCode mode) {
        this.mode = mode;
        this.injector = new FailInjector(mode, FailInjector.defaultStatus(mode));
    }

    @Override
    public String providerName() {
        return "failing-gen:" + mode.name();
    }

    @Override
    public GenResult generate(GenRequest req) {
        injector.hit(req);
        throw new IllegalStateException("unreachable");
    }

    public int calls() {
        return injector.calls();
    }
}
