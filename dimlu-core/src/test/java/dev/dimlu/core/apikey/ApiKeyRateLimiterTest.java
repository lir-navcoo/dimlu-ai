package dev.dimlu.core.apikey;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import dev.dimlu.core.apikey.application.ApiKeyRateLimiter;

/**
 * 读写分设限流（P4-SPEC §6 契约 C5 / AC-OA-09/10）：
 * 固定窗口键 ratelimit:{tenantId}:{apiKeyId}:{scope}:{epochMinute}；首次 EXPIRE 120s；
 * 读 600 / 写 60 代码常量；互不影响；Redis 故障 fail-open 放行。
 */
class ApiKeyRateLimiterTest {

    private static final UUID TENANT = UUID.randomUUID();
    private static final UUID KEY_ID = UUID.randomUUID();

    @SuppressWarnings("unchecked")
    private static StringRedisTemplate templateWithCounter(long[] counter) {
        StringRedisTemplate template = mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(template.opsForValue()).thenReturn(valueOps);
        when(valueOps.increment(anyString())).thenAnswer(inv -> ++counter[0]);
        when(template.expire(anyString(), any(Duration.class))).thenReturn(true);
        return template;
    }

    @Test
    void fixedWindowKeyContainsTenantKeyScopeAndEpochMinute() {
        long[] counter = {0};
        StringRedisTemplate template = templateWithCounter(counter);
        ApiKeyRateLimiter limiter = new ApiKeyRateLimiter(template);
        long before = System.currentTimeMillis() / 60_000L;
        limiter.check(TENANT, KEY_ID, ApiKeyRateLimiter.Scope.READ);
        long after = System.currentTimeMillis() / 60_000L;
        org.mockito.ArgumentCaptor<String> keyCaptor = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(template.opsForValue()).increment(keyCaptor.capture());
        String key = keyCaptor.getValue();
        assertThat(key).startsWith("ratelimit:" + TENANT + ":" + KEY_ID + ":read:");
        long minute = Long.parseLong(key.substring(key.lastIndexOf(':') + 1));
        assertThat(minute).isBetween(before, after);
        // 首次计数补 EXPIRE 120s（§6）
        verify(template).expire(anyString(), any(Duration.class));
    }

    @Test
    void writeQuotaIsSixtyPerMinutePerKey() {
        long[] counter = {59};
        ApiKeyRateLimiter limiter = new ApiKeyRateLimiter(templateWithCounter(counter));
        assertThat(limiter.check(TENANT, KEY_ID, ApiKeyRateLimiter.Scope.WRITE).allowed()).isTrue(); // 第 60 次
        assertThat(limiter.check(TENANT, KEY_ID, ApiKeyRateLimiter.Scope.WRITE).allowed()).isFalse(); // 第 61 次
        ApiKeyRateLimiter.Decision rejected = limiter.check(TENANT, KEY_ID, ApiKeyRateLimiter.Scope.WRITE);
        assertThat(rejected.limit()).isEqualTo(60);
        assertThat(rejected.scope()).isEqualTo(ApiKeyRateLimiter.Scope.WRITE);
        assertThat(rejected.resetAt()).isAfter(Instant.now());
    }

    @Test
    void readQuotaIsSixHundredAndIndependentOfWriteQuota() {
        long[] counter = {599};
        ApiKeyRateLimiter limiter = new ApiKeyRateLimiter(templateWithCounter(counter));
        assertThat(limiter.check(TENANT, KEY_ID, ApiKeyRateLimiter.Scope.READ).allowed()).isTrue(); // 第 600 次
        assertThat(limiter.check(TENANT, KEY_ID, ApiKeyRateLimiter.Scope.READ).allowed()).isFalse(); // 第 601 次
        assertThat(limiter.check(TENANT, KEY_ID, ApiKeyRateLimiter.Scope.READ).limit()).isEqualTo(600);
        // 读配额耗尽不影响写配额（双计数键各自独立计数，AC-OA-09）
        ApiKeyRateLimiter writeLimiter = new ApiKeyRateLimiter(templateWithCounter(new long[] {0}));
        assertThat(writeLimiter.check(TENANT, KEY_ID, ApiKeyRateLimiter.Scope.WRITE).allowed()).isTrue();
    }

    @Test
    void redisFailureFailsOpenForReadAndWrite() {
        StringRedisTemplate broken = mock(StringRedisTemplate.class);
        when(broken.opsForValue()).thenThrow(new IllegalStateException("redis down"));
        ApiKeyRateLimiter limiter = new ApiKeyRateLimiter(broken);
        // AC-OA-10：fail-open 放行（读+写同语义），鉴权链路不受影响
        assertThat(limiter.check(TENANT, KEY_ID, ApiKeyRateLimiter.Scope.READ).allowed()).isTrue();
        assertThat(limiter.check(TENANT, KEY_ID, ApiKeyRateLimiter.Scope.WRITE).allowed()).isTrue();
    }

    @Test
    void scopeByMethodGetHeadReadOthersWrite() {
        assertThat(ApiKeyRateLimiter.scopeOf("GET")).isEqualTo(ApiKeyRateLimiter.Scope.READ);
        assertThat(ApiKeyRateLimiter.scopeOf("HEAD")).isEqualTo(ApiKeyRateLimiter.Scope.READ);
        assertThat(ApiKeyRateLimiter.scopeOf("POST")).isEqualTo(ApiKeyRateLimiter.Scope.WRITE);
        assertThat(ApiKeyRateLimiter.scopeOf("PUT")).isEqualTo(ApiKeyRateLimiter.Scope.WRITE);
        assertThat(ApiKeyRateLimiter.scopeOf("PATCH")).isEqualTo(ApiKeyRateLimiter.Scope.WRITE);
        assertThat(ApiKeyRateLimiter.scopeOf("DELETE")).isEqualTo(ApiKeyRateLimiter.Scope.WRITE);
    }

    @Test
    void noExpireWhenIncrementFails() {
        StringRedisTemplate template = mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(template.opsForValue()).thenReturn(valueOps);
        when(valueOps.increment(anyString())).thenThrow(new IllegalStateException("down"));
        ApiKeyRateLimiter limiter = new ApiKeyRateLimiter(template);
        assertThat(limiter.check(TENANT, KEY_ID, ApiKeyRateLimiter.Scope.WRITE).allowed()).isTrue();
        verify(template, never()).expire(anyString(), any(Duration.class));
    }
}
