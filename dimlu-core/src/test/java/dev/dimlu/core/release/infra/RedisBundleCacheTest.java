package dev.dimlu.core.release.infra;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import dev.dimlu.core.release.application.BundleCacheStats;

/** #107a：Redis 适配层的异常必须被吞掉并记降级事件，不向上抛 500。 */
class RedisBundleCacheTest {

    @SuppressWarnings("unchecked")
    @Test
    void redisFailureIsSwallowedAndCounted() {
        StringRedisTemplate template = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(template.opsForValue()).thenReturn(ops);
        when(ops.get("bundle:t:k")).thenThrow(new RedisConnectionFailureException("down"));
        doThrow(new RedisConnectionFailureException("down")).when(ops).set(
                org.mockito.ArgumentMatchers.eq("bundle:t:k"),
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.any(java.time.Duration.class));
        when(template.delete("bundle:t:k")).thenThrow(new RedisConnectionFailureException("down"));

        BundleCacheStats stats = new BundleCacheStats();
        RedisBundleCache cache = new RedisBundleCache(template, stats);

        assertEquals(Optional.empty(), cache.get("bundle:t:k"));
        assertDoesNotThrow(() -> cache.put("bundle:t:k", "{}".getBytes(StandardCharsets.UTF_8)));
        assertDoesNotThrow(() -> cache.delete("bundle:t:k"));
        assertEquals(3L, stats.snapshot().get("bundle.cache.redis_failure"));
    }

    /**
     * #108 A2：模拟 Redis 宕机时 Lettuce 的长超时——put/delete 必须与 get 一样
     * 受 50ms 预算约束，慢调用不得把等待时间叠加到用户请求上；失败仍记降级事件。
     */
    @Test
    @SuppressWarnings("unchecked")
    void slowPutAndDeleteAreBoundedByBudgetAndRecorded() {
        StringRedisTemplate template = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(template.opsForValue()).thenReturn(ops);
        doAnswer(invocation -> {
            Thread.sleep(800); // 远大于 50ms 预算，模拟 Redis 连接挂起
            return null;
        }).when(ops).set(anyString(), anyString(), any(Duration.class));
        doAnswer(invocation -> {
            Thread.sleep(800);
            return null;
        }).when(template).delete(anyString());

        BundleCacheStats stats = new BundleCacheStats();
        RedisBundleCache cache = new RedisBundleCache(template, stats);

        long putStart = System.nanoTime();
        cache.put("bundle:t:k", "{}".getBytes(StandardCharsets.UTF_8));
        long putMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - putStart);
        assertTrue(putMs < 500, "put 被慢 Redis 阻塞：" + putMs + "ms");

        long deleteStart = System.nanoTime();
        cache.delete("bundle:t:k");
        long deleteMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - deleteStart);
        assertTrue(deleteMs < 500, "delete 被慢 Redis 阻塞：" + deleteMs + "ms");

        assertEquals(2L, stats.snapshot().get("bundle.cache.redis_failure"));
    }
}
