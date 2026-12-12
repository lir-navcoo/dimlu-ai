package dev.dimlu.core.release.infra;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import dev.dimlu.core.release.application.BundleCacheStats;
import dev.dimlu.core.release.port.BundleCache;

/**
 * Redis bundle 缓存（#107a）：GET 预算 50ms（给 200ms 门限留余量），
 * 连接失败/超时/异常一律记降级事件并返回 empty，由上层回源 RustFS；
 * 写/删失败同样不阻塞主流程。key 由上层构造，已含 tenant_id。
 *
 * <p>#108 A2：put/delete 与 get 采用同一 50ms 异步预算。此前写路径同步等
 * Lettuce 超时（Redis 宕机约 3.08s），虽仍返回 200 但拖慢 MISS/降级请求；
 * 现在慢/挂的 Redis 只让缓存写入失效，绝不把等待时间加到用户请求上。
 */
@Component
public final class RedisBundleCache implements BundleCache {

    private static final Logger log = LoggerFactory.getLogger(RedisBundleCache.class);
    private static final long GET_BUDGET_MS = 50;
    /** 与 GET 同一预算，避免写路径把 Lettuce 超时叠加到请求延迟上。 */
    private static final long WRITE_BUDGET_MS = 50;
    private static final Duration TTL = Duration.ofDays(7);

    private final StringRedisTemplate redis;
    private final BundleCacheStats stats;

    public RedisBundleCache(StringRedisTemplate redis, BundleCacheStats stats) {
        this.redis = redis;
        this.stats = stats;
    }

    /** 读路径带 50ms 硬预算；慢/挂的 Redis 只造成一次 MISS，不拖垮请求。 */
    @Override
    public Optional<byte[]> get(String key) {
        CompletableFuture<Optional<byte[]>> future =
                CompletableFuture.supplyAsync(() -> readRaw(key), ForkJoinPool.commonPool());
        try {
            return future.get(GET_BUDGET_MS, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            future.cancel(true);
            degrade("get timeout", key, e);
            return Optional.empty();
        } catch (InterruptedException e) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            degrade("get interrupted", key, e);
            return Optional.empty();
        } catch (ExecutionException e) {
            degrade("get failed", key, e.getCause() == null ? e : e.getCause());
            return Optional.empty();
        }
    }

    private Optional<byte[]> readRaw(String key) {
        try {
            String value = redis.opsForValue().get(key);
            return value == null ? Optional.empty()
                    : Optional.of(value.getBytes(StandardCharsets.UTF_8));
        } catch (RuntimeException e) {
            degrade("read failed", key, e);
            return Optional.empty();
        }
    }

    /** 写路径带 50ms 硬预算：失败/超时只记降级事件，绝不回传错误给前端。 */
    @Override
    public void put(String key, byte[] value) {
        runWithBudget(() -> redis.opsForValue().set(key, new String(value, StandardCharsets.UTF_8), TTL),
                "put", key);
    }

    /** 删路径与写路径同一预算，保证坏值精确删除也不阻塞主流程。 */
    @Override
    public void delete(String key) {
        runWithBudget(() -> redis.delete(key), "delete", key);
    }

    /**
     * 把写/删操作放进公共池并用与 get 一致的预算等待；超时先 cancel 再记降级。
     *
     * <p>顺序约束：delete() 在返回前其 future 已结算（正常路径），因此
     * ReleaseService 中"坏值先删、回源后再写回"的先后关系不被异步打乱。
     */
    private void runWithBudget(Runnable action, String op, String key) {
        CompletableFuture<Void> future = CompletableFuture.runAsync(action, ForkJoinPool.commonPool());
        try {
            future.get(WRITE_BUDGET_MS, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            future.cancel(true);
            degrade(op + " timeout", key, e);
        } catch (InterruptedException e) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            degrade(op + " interrupted", key, e);
        } catch (ExecutionException e) {
            degrade(op + " failed", key, e.getCause() == null ? e : e.getCause());
        }
    }

    /** 结构化 warn：只记 key 与异常类型，不记 bundle 内容/凭据。 */
    private void degrade(String event, String key, Throwable cause) {
        stats.recordRedisFailure();
        log.warn("bundle_cache_degrade event={} key={} cause={}", event, key,
                cause.getClass().getSimpleName());
    }
}
