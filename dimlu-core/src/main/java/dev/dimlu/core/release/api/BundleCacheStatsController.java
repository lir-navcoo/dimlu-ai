package dev.dimlu.core.release.api;
// SECURITY-WAIVER E08: P1 契约 §1.3 明确内网可信、无 token 认证；WebConfig:21 的 TenantInterceptor 对所有 /api/** 请求执行 guard，从 env 注入 tenant/user 到 ThreadLocal，本端点不读取也不返回该上下文。
// 响应只含 bundle.cache.{hit,miss,bad_value,redis_failure,store_fallback} 五个进程级聚合计数（BundleCacheStats.snapshot），供 QA 与 X-Bundle-Cache 响应头交叉验证缓存命中（#107a）；不含业务数据、租户标识或 token。
// 边界：若部署变为公网可达或多租户，须迁至 /internal/** 或加鉴权并按 tenant 分键。

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import dev.dimlu.core.common.api.ApiResponse;
import dev.dimlu.core.release.application.BundleCacheStats;

/** #107a 可观测端点：QA 用计数与逐请求 X-Bundle-Cache 头交叉验证 HIT 样本。 */
@RestController
@RequestMapping("/api/v1/bundle-cache")
public class BundleCacheStatsController {

    private final BundleCacheStats stats;

    public BundleCacheStatsController(BundleCacheStats stats) {
        this.stats = stats;
    }

    @GetMapping("/stats")
    public ApiResponse<Object> stats() {
        return ApiResponse.ok(stats.snapshot());
    }
}
