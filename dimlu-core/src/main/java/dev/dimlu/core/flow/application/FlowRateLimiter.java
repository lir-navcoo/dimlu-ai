package dev.dimlu.core.flow.application;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * 流程触发限流（P4-SPEC-ORCHESTRATION §7.2/§8.2）：Redis 固定窗口，复用 C7 限流组件同款模式
 * （ApiKeyRateLimiter 先例）。键 flowlimit:{tenantId}:{subject}:{scope}:{epochMinute}；
 * 代码常量写死（manual 10/min/user、webhook 30/min/hook，不开 env 口）。
 * scope 取值 = RATE_LIMITED.data.scope 枚举扩值（E15 知会，非新错误码）。
 * Redis 故障 fail-open（AC-OA-10 同源：限流是保护性准入门禁，非数据完整性门禁）+ 告警日志。
 */
@Component
public class FlowRateLimiter {

    private static final Logger log = LoggerFactory.getLogger(FlowRateLimiter.class);
    static final long WINDOW_SECONDS = 120;

    public static final int MANUAL_LIMIT_PER_MINUTE = 10;
    public static final int WEBHOOK_LIMIT_PER_MINUTE = 30;
    public static final String SCOPE_FLOW_MANUAL = "flow-manual";
    public static final String SCOPE_FLOW_WEBHOOK = "flow-webhook";

    public record Decision(boolean allowed, int limit, Instant resetAt, String scope) {}

    private final StringRedisTemplate redis;

    public FlowRateLimiter(StringRedisTemplate redis) {
        this.redis = redis;
    }

    /** 固定窗口计数；subject = userId（manual）或 hookId（webhook），tenant 三段防跨租户计数污染。 */
    public Decision check(UUID tenantId, String subject, String scope, int limit) {
        long epochMinute = System.currentTimeMillis() / 60_000L;
        Instant resetAt = Instant.ofEpochMilli((epochMinute + 1) * 60_000L);
        String key = "flowlimit:" + tenantId + ":" + subject + ":" + scope + ":" + epochMinute;
        try {
            Long count = redis.opsForValue().increment(key);
            if (count != null && count == 1L) {
                redis.expire(key, Duration.ofSeconds(WINDOW_SECONDS));
            }
            if (count != null && count > limit) {
                return new Decision(false, limit, resetAt, scope);
            }
            return new Decision(true, limit, resetAt, scope);
        } catch (RuntimeException e) {
            log.warn("flow_ratelimit_failopen tenantId={} subject={} scope={} cause={}",
                    tenantId, subject, scope, e.getClass().getSimpleName());
            return new Decision(true, limit, resetAt, scope);
        }
    }
}
