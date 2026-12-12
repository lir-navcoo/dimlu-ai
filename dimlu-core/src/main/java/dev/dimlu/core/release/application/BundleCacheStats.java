package dev.dimlu.core.release.application;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import org.springframework.stereotype.Component;

/**
 * bundle 缓存可观测计数（#107a）：供 QA 用计数与逐请求响应头交叉验证 HIT 样本。
 * 名称为稳定监控键，不因实现变更而改。
 */
@Component
public final class BundleCacheStats {

    private final AtomicLong hit = new AtomicLong();
    private final AtomicLong miss = new AtomicLong();
    private final AtomicLong badValue = new AtomicLong();
    private final AtomicLong redisFailure = new AtomicLong();
    private final AtomicLong storeFallback = new AtomicLong();

    public void recordHit() { hit.incrementAndGet(); }
    public void recordMiss() { miss.incrementAndGet(); }
    public void recordBadValue() { badValue.incrementAndGet(); }
    public void recordRedisFailure() { redisFailure.incrementAndGet(); }
    public void recordStoreFallback() { storeFallback.incrementAndGet(); }

    /** 快照：键名即监控指标名，QA 断言用。 */
    public Map<String, Long> snapshot() {
        Map<String, Long> out = new LinkedHashMap<>();
        out.put("bundle.cache.hit", hit.get());
        out.put("bundle.cache.miss", miss.get());
        out.put("bundle.cache.bad_value", badValue.get());
        out.put("bundle.cache.redis_failure", redisFailure.get());
        out.put("bundle.cache.store_fallback", storeFallback.get());
        return out;
    }
}
