package com.mangaflow.config;

import com.mangaflow.ai.gen.GenProvider;
import com.mangaflow.ai.gen.MockGenProvider;
import com.mangaflow.ai.gen.OpenAiCompatGenProvider;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 图像生成 provider 的手工选择（替代原先的 @ConditionalOnProperty 自动装配）。
 *
 * 判定写死、不静默回落：
 * - effectiveImageProvider = app.ai.imageProvider（为空则沿用 app.ai.provider）
 * - = mock              → MockGenProvider（本地占位图，零依赖）
 * - = openai 且 imageBaseUrl 非空 → OpenAiCompatGenProvider（直连真实图像上游）
 * - = openai 且 imageBaseUrl 为空 → 启动 fail-fast（缺配置不许假装能生图）
 * - 其它取值 → 启动 fail-fast
 */
@Slf4j
@Configuration
public class GenProviderConfig {

    @Bean
    public GenProvider genProvider(AppProperties props, ObjectMapper objectMapper) {
        AppProperties.Ai ai = props.getAi();
        String imageProvider = ai.effectiveImageProvider();
        log.info("image provider resolved: {} (text provider={}, imageBaseUrl {}configured)",
                imageProvider, ai.getProvider(),
                (ai.getImageBaseUrl() == null || ai.getImageBaseUrl().isBlank()) ? "NOT " : "");

        if ("mock".equals(imageProvider)) {
            return new MockGenProvider();
        }
        if ("openai".equals(imageProvider)) {
            if (ai.getImageBaseUrl() == null || ai.getImageBaseUrl().isBlank()) {
                throw new IllegalStateException(
                        "app.ai.imageProvider=openai 但 app.ai.imageBaseUrl 为空；"
                                + "要么配置 AI_IMAGE_BASE_URL 指向真实图像上游，要么显式设 AI_IMAGE_PROVIDER=mock。");
            }
            return new OpenAiCompatGenProvider(props, objectMapper);
        }
        throw new IllegalStateException("不支持的 app.ai.imageProvider: " + imageProvider
                + "（仅支持 mock / openai）");
    }
}
