package dev.dimlu.core.release.api;
// SECURITY-WAIVER E08: 认证由认证拦截器承担（dimlu.auth.mode=jwt 下 Bearer 强制，P2-SPEC-JWT §4.3）；mode=env 沿用 P1 §1.3 显式风险；租户隔离由 TenantLineInnerInterceptor 按 tenant_id 过滤（E09）。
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
