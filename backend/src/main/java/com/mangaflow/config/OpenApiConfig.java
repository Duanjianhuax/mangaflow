package com.mangaflow.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI mangaFlowOpenApi() {
        return new OpenAPI().info(new Info()
                .title("MangaFlow API")
                .version("1.0.0")
                .description("AI 漫剧制作与短剧投流一体化平台 - 接口文档"));
    }
}
