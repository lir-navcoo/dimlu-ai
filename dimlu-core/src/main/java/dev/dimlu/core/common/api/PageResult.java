package dev.dimlu.core.common.api;

import java.util.List;

/**
 * 分页响应（P1-SPEC §4.1 / P2-SPEC §3.1）：{items, total, page, limit, hasMore}。
 * hasMore = page * limit < total，只在 of() 计算一次，调用点不得各算各的。
 */
public record PageResult<T>(List<T> items, long total, long page, int limit, boolean hasMore) {

    public static <T> PageResult<T> of(List<T> items, long total, long page, int limit) {
        return new PageResult<>(List.copyOf(items), total, page, limit, page * limit < total);
    }
}
