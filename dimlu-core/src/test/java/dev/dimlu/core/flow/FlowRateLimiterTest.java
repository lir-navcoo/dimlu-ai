package dev.dimlu.core.flow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import dev.dimlu.core.common.api.BusinessException;
import dev.dimlu.core.common.context.TenantContext;
import dev.dimlu.core.flow.application.FlowRateLimiter;

/** 限流契约（§7.2/§8.2）：固定窗口、scope 扩值、fail-open（AC-OA-10 同源）。 */
class FlowRateLimiterTest {

    private static final UUID TENANT = UUID.randomUUID();

    private StringRedisTemplate redis;
    private ValueOperations<String, String> valueOps;
    private FlowRateLimiter limiter;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        redis = mock(StringRedisTemplate.class);
        valueOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        limiter = new FlowRateLimiter(redis);
    }

    @Test
    void manualScopeAllowedWithinTenPerMinute() {
        when(valueOps.increment(anyString())).thenReturn(5L);
        FlowRateLimiter.Decision d = limiter.check(TENANT, "user-1", FlowRateLimiter.SCOPE_FLOW_MANUAL, 10);
        assertThat(d.allowed()).isTrue();
        assertThat(d.scope()).isEqualTo("flow-manual");
        assertThat(d.limit()).isEqualTo(10);
    }

    @Test
    void eleventhCallWithinMinuteIsBlockedWithResetAtAndScope() {
        when(valueOps.increment(anyString())).thenReturn(11L);
        FlowRateLimiter.Decision d = limiter.check(TENANT, "user-1", FlowRateLimiter.SCOPE_FLOW_MANUAL, 10);
        assertThat(d.allowed()).isFalse();
        assertThat(d.limit()).isEqualTo(10);
        assertThat(d.resetAt()).isAfter(java.time.Instant.now());
        assertThat(d.scope()).isEqualTo("flow-manual");
    }

    @Test
    void webhookScopeCarriesContractValue() {
        when(valueOps.increment(anyString())).thenReturn(31L);
        FlowRateLimiter.Decision d = limiter.check(TENANT, "hook-1",
                FlowRateLimiter.SCOPE_FLOW_WEBHOOK, 30);
        assertThat(d.allowed()).isFalse();
        assertThat(d.scope()).isEqualTo("flow-webhook");
    }

    @Test
    void redisFailureFailsOpenWithSameEnvelopeShape() {
        when(valueOps.increment(anyString())).thenThrow(new IllegalStateException("redis down"));
        FlowRateLimiter.Decision d = limiter.check(TENANT, "user-1", FlowRateLimiter.SCOPE_FLOW_MANUAL, 10);
        assertThat(d.allowed()).isTrue(); // 保护性准入门禁 fail-open（AC-OA-10 同源裁定）
        assertThat(d.scope()).isEqualTo("flow-manual");
    }

    @Test
    void keyCarriesTenantSubjectScopeAndMinuteSegments() {
        java.util.List<String> keys = new java.util.ArrayList<>();
        when(valueOps.increment(anyString())).thenAnswer(inv -> {
            keys.add(inv.getArgument(0));
            return 1L;
        });
        limiter.check(TENANT, "user-9", FlowRateLimiter.SCOPE_FLOW_MANUAL, 10);
        assertThat(keys.get(0)).startsWith("flowlimit:" + TENANT + ":user-9:flow-manual:");
    }

    @Test
    void envelopeDataCarriesLimitResetAtScope() {
        when(valueOps.increment(anyString())).thenReturn(11L);
        FlowRateLimiter.Decision d = limiter.check(TENANT, "u", FlowRateLimiter.SCOPE_FLOW_MANUAL, 10);
        Map<String, Object> data = Map.of("limit", d.limit(), "resetAt", d.resetAt().toString(),
                "scope", d.scope());
        assertThat(data.get("scope")).isEqualTo("flow-manual");
    }
}
