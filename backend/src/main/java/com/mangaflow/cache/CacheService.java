package com.mangaflow.cache;

import java.time.Duration;

/**
 * 缓存抽象：dev 用进程内实现（零中间件启动），prod 切 Redis。
 * 设计要点：把「缓存」抽成接口而不是直接 @@Autowired RedisTemplate，才能在无 Redis 环境下跑单测和本地演示。
 */
public interface CacheService {

    <T> T get(String key, Class<T> type);

    void set(String key, Object value, Duration ttl);

    void evict(String key);

    /** 计数器（限流/额度用），返回自增后的值 */
    long incr(String key, long delta, Duration ttl);

    /** 简易分布式锁：抢到返回 true */
    boolean tryLock(String key, Duration ttl);

    void unlock(String key);
}
