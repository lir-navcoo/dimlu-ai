package dev.dimlu.core.common.api;

import java.util.List;
import java.util.Map;

/**
 * 分页请求解析（P1-SPEC §4.1 分页契约 / P2-SPEC §3.1）：
 * page 默认 1、>=1；limit 默认 20、取值 [1,100]。
 * 越界返回 400 VALIDATION_FAILED，不静默 clamp（AC-P2-02，显式失败纪律）。
 */
public record PageQuery(long page, int limit) {

    public static final long DEFAULT_PAGE = 1L;
    public static final int DEFAULT_LIMIT = 20;
    public static final int MAX_LIMIT = 100;

    public static PageQuery parse(String pageRaw, String limitRaw) {
        long page = DEFAULT_PAGE;
        int limit = DEFAULT_LIMIT;

        if (pageRaw != null) {
            try {
                page = Long.parseLong(pageRaw.trim());
            } catch (NumberFormatException e) {
                throw invalid("/page", pageRaw);
            }
        }
        if (limitRaw != null) {
            try {
                limit = Integer.parseInt(limitRaw.trim());
            } catch (NumberFormatException e) {
                throw invalid("/limit", limitRaw);
            }
        }
        if (page < 1) throw invalid("/page", pageRaw);
        if (limit < 1 || limit > MAX_LIMIT) throw invalid("/limit", limitRaw);
        return new PageQuery(page, limit);
    }

    private static BusinessException invalid(String path, String raw) {
        return BusinessException.badRequest(List.of(Map.of(
                "path", path, "code", "invalid", "message",
                "page must be >= 1 and limit must be within [1," + MAX_LIMIT + "]")));
    }
}
