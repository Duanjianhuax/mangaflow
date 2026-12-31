package com.mangaflow.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mangaflow.ai.gen.GenProvider;
import com.mangaflow.ai.gen.MockGenProvider;
import com.mangaflow.ai.gen.OpenAiCompatGenProvider;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 图像 provider 手工选择的三条判定：不静默回落。
 * 纯单元测试，不启 Spring 上下文。
 */
class GenProviderConfigTest {

    private final GenProviderConfig config = new GenProviderConfig();
    private final ObjectMapper mapper = new ObjectMapper();

    private AppProperties props(String textProvider, String imageProvider, String imageBaseUrl) {
        AppProperties p = new AppProperties();
        p.getAi().setProvider(textProvider);
        p.getAi().setImageProvider(imageProvider);
        p.getAi().setImageBaseUrl(imageBaseUrl);
        return p;
    }

    @Test
    @DisplayName("imageProvider 为空 → 沿用文本 provider；文本=mock 时选 Mock")
    void inheritsTextProvider() {
        GenProvider gp = config.genProvider(props("mock", null, null), mapper);
        assertThat(gp).isInstanceOf(MockGenProvider.class);
        assertThat(gp.providerName()).isEqualTo("mock-gen");
    }

    @Test
    @DisplayName("provider=openai 但 imageBaseUrl 为空 → 启动 fail-fast（不静默回落 mock）")
    void failFastWhenOpenaiWithoutImageUrl() {
        assertThatThrownBy(() -> config.genProvider(props("openai", null, null), mapper))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("imageBaseUrl");
    }

    @Test
    @DisplayName("显式 imageProvider=mock（文本 openai）→ 选 Mock，即「文本真、图像 mock」混合态")
    void explicitMockOverridesOpenaiText() {
        GenProvider gp = config.genProvider(props("openai", "mock", null), mapper);
        assertThat(gp).isInstanceOf(MockGenProvider.class);
    }

    @Test
    @DisplayName("imageProvider=openai 且 imageBaseUrl 非空 → 选真实上游")
    void openaiWithImageUrl() {
        GenProvider gp = config.genProvider(props("openai", "openai", "http://img.local/v1"), mapper);
        assertThat(gp).isInstanceOf(OpenAiCompatGenProvider.class);
    }

    @Test
    @DisplayName("非法 imageProvider → fail-fast")
    void rejectsUnknownProvider() {
        assertThatThrownBy(() -> config.genProvider(props("openai", "banana", null), mapper))
                .isInstanceOf(IllegalStateException.class);
    }
}
