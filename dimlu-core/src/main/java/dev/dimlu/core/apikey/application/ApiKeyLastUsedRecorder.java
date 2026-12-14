package dev.dimlu.core.apikey.application;

import java.time.Instant;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import dev.dimlu.core.apikey.port.ApiKeyRepository;

/**
 * last_used_at 延迟批量落库（P4-SPEC §5.3 已知坑 2 定案）：内存聚合 + 60s 定期批量写，
 * 避免每请求写放大；字段语义登记为「最近使用（分钟级延迟）」。限流计数走 Redis 不走该列（§5.3）。
 */
@Component
public class ApiKeyLastUsedRecorder {

    private static final Logger log = LoggerFactory.getLogger(ApiKeyLastUsedRecorder.class);

    private final ApiKeyRepository repository;
    /** keyId -> 最近使用时刻（只保留最新值，批量合并同一 key 的高频请求）。 */
    private final Map<UUID, Instant> pending = new ConcurrentHashMap<>();

    public ApiKeyLastUsedRecorder(ApiKeyRepository repository) {
        this.repository = repository;
    }

    /** 请求路径调用：纯内存写，O(1)，绝不阻塞认证链路。 */
    public void touch(UUID keyId) {
        pending.put(keyId, Instant.now());
    }

    /** 每 60s 批量落库（fixedDelay：上一轮结束再计时，不叠加）；失败只告警不重试。 */
    @Scheduled(fixedDelay = 60_000, initialDelay = 60_000)
    public void flush() {
        if (pending.isEmpty()) return;
        Iterator<Map.Entry<UUID, Instant>> it = pending.entrySet().iterator();
        int flushed = 0;
        while (it.hasNext()) {
            Map.Entry<UUID, Instant> entry = it.next();
            try {
                repository.touchLastUsed(entry.getKey(), entry.getValue());
                it.remove();
                flushed++;
            } catch (RuntimeException e) {
                log.warn("key_last_used_flush_failed keyId={} cause={}", entry.getKey(),
                        e.getClass().getSimpleName());
                it.remove(); // 分钟级延迟字段，单轮失败不积累
            }
        }
        if (flushed > 0) {
            log.debug("key_last_used_flushed count={}", flushed);
        }
    }
}
