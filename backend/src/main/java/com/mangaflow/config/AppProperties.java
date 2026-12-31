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
    private Storage storage = new Storage();
    private Cors cors = new Cors();

    @Data
    public static class Jwt {
        private String secret;
        private long expireMinutes = 720;
    }

    @Data
    public static class Ai {
        /** mock / openai */
        private String provider = "mock";
        private String baseUrl;
        private String apiKey;
        private String model;
        private double temperature = 0.8;

        /**
         * 图像链路独立配置：直连真实图像上游（豆包方舟 / 即梦等）。
         * 与文本链路分开，因为 relaymeter 尚未实现 /v1/images/generations（见 README 已知边界）。
         * provider = mock 时忽略这些字段；provider = openai 时用于 OpenAiCompatGenProvider。
         */
        private String imageBaseUrl;
        private String imageApiKey;
        private String imageModel = "doubao-seedream-3-0-t2i-250415";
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
