package dev.dimlu.core.apikey.application;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * key 维度读写分设限流（P4-SPEC §6，契约 C5）：Redis 固定窗口计数，
 * 键 ratelimit:{tenantId}:{apiKeyId}:{scope}:{epochMinute}（tenantId+keyId+scope 三段防跨租户计数污染），
 * INCR + 首次 EXPIRE 120s；计数 > 阈值 -> 429。
 * 配额代码常量写死（读 600 / 写 60 per min/key，不开 env 口，对齐 P3 白名单纪律）；
 * scope 按 HTTP 方法：GET/HEAD 计读，POST/PUT/PATCH/DELETE 计写。
 * Redis 故障 fail-open（读+写同样放行 + 告警日志，AC-OA-10）：限流是保护性准入门禁，
 * 不是数据完整性门禁；写滥用由全量写审计事后追责（§6）。
 */
@Component
public class ApiKeyRateLimiter {

    private static final Logger log = LoggerFactory.getLogger(ApiKeyRateLimiter.class);

    /** 代码常量写死（P4-SPEC §6 / 待拍板 #6 签定：真实接入不足时回 SPEC 改常量发版）。 */
    public static final int READ_LIMIT_PER_MINUTE = 600;
    public static final int WRITE_LIMIT_PER_MINUTE = 60;
    static final long WINDOW_SECONDS = 120;

    public enum Scope { READ, WRITE

        ;
        public String wireValue() { return name().toLowerCase(); }
    }

    /** 裁决结果：allowed=false 时携带 429 data 三字段（limit/resetAt/scope）；
     *  429 响应由 ApiKeyOpenApiGate 统一写出，附 Retry-After 头（E38）。 */
    public record Decision(boolean allowed, int limit, Instant resetAt, Scope scope) {}

    private final StringRedisTemplate redis;

    public ApiKeyRateLimiter(StringRedisTemplate redis) {
        this.redis = redis;
    }

    /** scope 判定唯一实现：GET/HEAD 计读，其余方法（POST/PUT/PATCH/DELETE）计写（§6）。 */
    public static Scope scopeOf(String method) {
        return "GET".equalsIgnoreCase(method) || "HEAD".equalsIgnoreCase(method)
                ? Scope.READ : Scope.WRITE;
    }

    public static int limitOf(Scope scope) {
        return scope == Scope.READ ? READ_LIMIT_PER_MINUTE : WRITE_LIMIT_PER_MINUTE;
    }

    /**
     * 固定窗口计数。返回 allowed=false 时调用方必须以 429 RATE_LIMITED 短路；
     * Redis 异常/超时一律 fail-open 放行并记 warn（告警语义：限流失效，运维介入）。
     */
    public Decision check(UUID tenantId, UUID keyId, Scope scope) {
        long epochMinute = System.currentTimeMillis() / 60_000L;
        Instant resetAt = Instant.ofEpochMilli((epochMinute + 1) * 60_000L);
        int limit = limitOf(scope);
        String key = "ratelimit:" + tenantId + ":" + keyId + ":" + scope.wireValue() + ":" + epochMinute;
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
            // fail-open（AC-OA-10）：放行 + 告警；含写开放下由写审计兜底可追责（§6）
            log.warn("ratelimit_failopen tenantId={} keyId={} scope={} cause={}", tenantId, keyId,
                    scope.wireValue(), e.getClass().getSimpleName());
            return new Decision(true, limit, resetAt, scope);
        }
    }
}
