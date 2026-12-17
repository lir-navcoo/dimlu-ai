package dev.dimlu.core.data.port;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

import dev.dimlu.core.data.domain.DataRow;

/** data_rows 端口（P4-SPEC-DATA §2.3）：tenant 条件由拦截器注入；app_id 显式携带（第二隔离维度，E09）。 */
public interface DataRowRepository {

    DataRow insert(DataRow row);

    Optional<DataRow> findById(UUID appId, UUID rowId);

    /** 分页 + 白名单 filter/sort（字段已由服务层按模型声明校验；值全部 #{} 参数绑定，E02）。
     * sortNumeric = 按声明 type 分派的数值序（number/integer -> ::numeric，NULLS LAST）。 */
    List<DataRow> findPage(UUID appId, String modelId, List<Filter> filters,
                           String sortField, boolean sortDesc, boolean sortNumeric, int limit, long offset);

    long count(UUID appId, String modelId, List<Filter> filters);

    /**
     * 导出流式读取（P4-SPEC-CONSOLE §4.3 #43）：JDBC fetchSize 流读，逐行回调消费，
     * 不缓存全量（无临时文件/无内存堆积）。sort/filter 语义与 findPage 逐字一致；
     * 软删行（deleted_at 非空）永不出现。回调内抛异常 = 终止流（实现须保证资源关闭）。
     */
    void streamAll(UUID appId, String modelId, List<Filter> filters,
                   String sortField, boolean sortDesc, boolean sortNumeric, Consumer<DataRow> consumer);

    /** CAS：WHERE id=? AND version=?；返回 false = 版本冲突（不自动覆盖，E05）。 */
    boolean casUpdate(UUID appId, UUID rowId, long expectedVersion, String dataJson);

    /** 软删守卫：重复删除返回 false（第二次 404，无二次副作用）。 */
    boolean softDelete(UUID appId, UUID rowId);

    /** filter 操作符白名单（§4.2 语义细则：field:eq|contains|gt:值）。 */
    record Filter(String field, Op op, String value) {
        public enum Op { EQ, CONTAINS, GT }
    }
}
