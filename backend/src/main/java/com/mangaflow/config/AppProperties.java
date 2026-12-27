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
