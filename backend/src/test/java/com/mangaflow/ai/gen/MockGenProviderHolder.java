package com.mangaflow.ai.gen;

/** 测试用的小工厂：在测试里直接 new MockGenProvider 而不依赖 Spring 上下文装配。 */
public final class MockGenProviderHolder {

    private MockGenProviderHolder() {
    }

    public static MockGenProvider instance() {
        return new MockGenProvider();
    }
}
