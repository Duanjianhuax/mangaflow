package com.mangaflow;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;

@EnableAsync
@EnableScheduling
@MapperScan("com.mangaflow.mapper")
@SpringBootApplication
public class MangaFlowApplication {

    public static void main(String[] args) {
        SpringApplication.run(MangaFlowApplication.class, args);
    }
}
