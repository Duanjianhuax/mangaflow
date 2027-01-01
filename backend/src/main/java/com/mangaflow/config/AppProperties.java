package com.mangaflow.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 集中管理自定义配置，避免业务代码里散落 @Value。
 */
@Data
@Component
@ConfigurationProperties(prefix = "app")
public class AppProperties {

    private Jwt jwt = new Jwt();
    private Ai ai = new Ai();
    private Script script = new Script();
    private Storage storage = new Storage();
    private Cors cors = new Cors();

    @Data
    public static class Jwt {
        private String secret;
        private long expireMinutes = 720;
    }

    @Data
    public static class Ai {
        /** mock / openai —— 文本链路（剧本/分镜）走这个 */
        private String provider = "mock";
        private String baseUrl;
        private String apiKey;
        private String model;
        private double temperature = 0.8;

        /**
         * 图像链路独立的 provider 选择：为空则沿用 {@code provider}。
         * 显式设 mock 表示「文本真、图像 mock」的混合态（不静默回落）。
         * 判定逻辑集中在 {@link com.mangaflow.config.GenProviderConfig}。
         */
        private String imageProvider;

        /**
         * 图像链路独立配置：直连真实图像上游（豆包方舟 / 即梦等）。
         * 与文本链路分开，因为 relaymeter 尚未实现 /v1/images/generations（见 README 已知边界）。
         * imageProvider = mock 时忽略这些字段；= openai 时用于 OpenAiCompatGenProvider。
         */
        private String imageBaseUrl;
        private String imageApiKey;
        private String imageModel = "doubao-seedream-3-0-t2i-250415";

        /** 生效的图像 provider：显式配置优先，否则沿用文本 provider。 */
        public String effectiveImageProvider() {
            return (imageProvider == null || imageProvider.isBlank()) ? provider : imageProvider;
        }
    }

    @Data
    public static class Script {
        /** 预扣估算所用的输出 token 上限（HOLD = ceil((estIn+maxTokens)/1000*rateOutput)） */
        private int maxTokens = 2048;
    }

    @Data
    public static class Storage {
        private String localDir = "./data/uploads";
    }

    @Data
    public static class Cors {
        private String allowedOrigins = "http://localhost:5173";
    }
}
