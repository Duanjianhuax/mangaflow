package com.mangaflow.cache;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 进程内缓存实现，用于本地开发 / 单测。
 * 只支持单机语义，多实例部署必须切 Redis（见 RedisCacheService）。
 */
@Service
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.cache.type", havingValue = "local", matchIfMissing = true)
public class LocalCacheService implements CacheService {

    private record Entry(Object value, long expireAt) {
        boolean expired() {
            return expireAt > 0 && System.currentTimeMillis() > expireAt;
        }
    }

    private final Map<String, Entry> store = new ConcurrentHashMap<>();
    private final Map<String, AtomicLong> counters = new ConcurrentHashMap<>();
    private final ObjectMapper objectMapper;

    @Override
    public <T> T get(String key, Class<T> type) {
        Entry e = store.get(key);
        if (e == null) {
            return null;
        }
        if (e.expired()) {
            store.remove(key);
            return null;
        }
        return type.isInstance(e.value()) ? type.cast(e.value()) : objectMapper.convertValue(e.value(), type);
    }

    @Override
    public void set(String key, Object value, Duration ttl) {
        long expireAt = ttl == null || ttl.isZero() ? 0 : System.currentTimeMillis() + ttl.toMillis();
        store.put(key, new Entry(value, expireAt));
    }

    @Override
    public void evict(String key) {
        store.remove(key);
        counters.remove(key);
    }

    @Override
    public long incr(String key, long delta, Duration ttl) {
        long v = counters.computeIfAbsent(key, k -> new AtomicLong(0)).addAndGet(delta);
        if (v == delta) {
            // 首次创建，记录过期时间
            long expireAt = ttl == null || ttl.isZero() ? 0 : System.currentTimeMillis() + ttl.toMillis();
            store.put("__ctr__" + key, new Entry(v, expireAt));
        }
        return v;
    }

    @Override
    public boolean tryLock(String key, Duration ttl) {
        long now = System.currentTimeMillis();
        long expireAt = now + (ttl == null ? 30_000 : ttl.toMillis());
        Entry prev = store.putIfAbsent("__lock__" + key, new Entry(1, expireAt));
        if (prev == null) {
            return true;
        }
        if (prev.expired()) {
            store.put("__lock__" + key, new Entry(1, expireAt));
            return true;
        }
        return false;
    }

    @Override
    public void unlock(String key) {
        store.remove("__lock__" + key);
    }
}
