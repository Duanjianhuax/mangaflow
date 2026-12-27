package com.mangaflow.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.ThreadPoolExecutor;

/**
 * AI 任务专用线程池：与 Web 请求线程隔离，避免大模型慢调用打满 Tomcat 线程池。
 * 关键参数：核心 8 / 队列 200 / 拒绝策略 CallerRuns 会让请求线程也变慢，这里改用 Abort 让上游快速失败。
 */
@Slf4j
@Configuration
public class AsyncConfig {

    @Bean("aiExecutor")
    public ThreadPoolTaskExecutor aiExecutor() {
        ThreadPoolTaskExecutor e = new ThreadPoolTaskExecutor();
        e.setCorePoolSize(8);
        e.setMaxPoolSize(16);
        e.setQueueCapacity(200);
        e.setKeepAliveSeconds(60);
        e.setThreadNamePrefix("ai-worker-");
        e.setRejectedExecutionHandler(new ThreadPoolExecutor.AbortPolicy());
        e.setWaitForTasksToCompleteOnShutdown(true);
        e.setAwaitTerminationSeconds(20);
        e.initialize();
        return e;
    }
}
