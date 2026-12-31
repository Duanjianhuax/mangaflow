package com.mangaflow.ai.gen;

import lombok.extern.slf4j.Slf4j;

import java.util.UUID;
/**
 * 零依赖演示用生成器：不开 API Key 也能把「创建任务 → 执行 → 出图」整条链路跑通。
 *
 * 关键约束：绝不返回外部图床（picsum 之类）——那会让面试官右键直连就穿帮。
 * 这里返回本地占位地址 /placeholders/{taskId}.svg，由 {@link com.mangaflow.controller.PlaceholderController} 当场合成一张 SVG。
 * 这就是「imageProvider=mock 时仍有本地占位产物」的落点。
 *
 * requestId 用固定前缀 mock- 标识，前端一眼能看出这是演示模式，不会被误当真实上游。
 *
 * 注意：不再用 @Service/@ConditionalOnProperty 自动装配——图像 provider 由 {@link GenProviderConfig}
 * 按 {@code app.ai.imageProvider} 手工选择，避免「配了真上游却悄悄回落 mock」。
 */
@Slf4j
public class MockGenProvider implements GenProvider {

    @Override
    public String providerName() {
        return "mock-gen";
    }

    @Override
    public GenResult generate(GenRequest req) {
        long start = System.currentTimeMillis();
        // 不做 sleep、不做随机失败：mock 就是稳定成功，失败注入只走 FailingGenProvider（测试专用）。
        String url = "/placeholders/" + req.taskId() + ".svg?type=" + safe(req.type())
                + "&p=" + truncate(safe(req.prompt()), 24);
        int latency = (int) (System.currentTimeMillis() - start);
        return new GenResult(url, providerName(), "mock-" + req.taskId() + "-" + UUID.randomUUID().toString().substring(0, 8),
                200, latency);
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }

    private static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }
}
