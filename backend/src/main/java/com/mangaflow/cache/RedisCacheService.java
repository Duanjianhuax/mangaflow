package com.mangaflow.cache;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;

@Slf4j
@Service
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.cache.type", havingValue = "redis")
public class RedisCacheService implements CacheService {

    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;

    @Override
    public <T> T get(String key, Class<T> type) {
        String json = redis.opsForValue().get(key);
        if (json == null) {
            return null;
        }
        try {
            return objectMapper.readValue(json, type);
        } catch (Exception e) {
            log.warn("cache deserialize fail, evict key={}", key, e);
            evict(key);
            return null;
        }
    }

    @Override
    public void set(String key, Object value, Duration ttl) {
        try {
            String json = objectMapper.writeValueAsString(value);
            if (ttl == null || ttl.isZero()) {
                redis.opsForValue().set(key, json);
            } else {
                redis.opsForValue().set(key, json, ttl);
            }
        } catch (Exception e) {
            log.warn("cache serialize fail, key={}", key, e);
        }
    }

    @Override
    public void evict(String key) {
        redis.delete(key);
    }

    @Override
    public long incr(String key, long delta, Duration ttl) {
        Long v = redis.opsForValue().increment(key, delta);
        if (v != null && v == delta && ttl != null) {
            redis.expire(key, ttl);
        }
        return v == null ? 0 : v;
    }

    @Override
    public boolean tryLock(String key, Duration ttl) {
        Boolean ok = redis.opsForValue().setIfAbsent("lock:" + key, "1", ttl == null ? Duration.ofSeconds(30) : ttl);
        return Boolean.TRUE.equals(ok);
    }

    @Override
    public void unlock(String key) {
        redis.delete("lock:" + key);
    }
}
