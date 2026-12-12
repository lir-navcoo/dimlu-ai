package dev.dimlu.core.release.api;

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
