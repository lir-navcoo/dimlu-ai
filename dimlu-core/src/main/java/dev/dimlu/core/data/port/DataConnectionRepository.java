package dev.dimlu.core.data.port;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import dev.dimlu.core.data.domain.DataConnection;

/**
 * data_connections 端口（P4-SPEC-DATA §2.4 + P4-SPEC-INTEGRATION §5）：
 * 只存 env 引用名或 v1 密文，不存明文凭据；tenant 条件由拦截器注入。
 */
public interface DataConnectionRepository {

    DataConnection insert(DataConnection connection);

    /** 归属(appId)+name 查找（复合唯一索引，uq_conn_app_name）。 */
    Optional<DataConnection> findByAppAndName(UUID appId, String name);

    Optional<DataConnection> findByAppAndId(UUID appId, UUID id);

    /** #38 分页列表（稳定排序；kind 可选过滤，null/空 = 全部）。 */
    List<DataConnection> listByApp(UUID appId, String kind, long offset, int limit);

    long countByApp(UUID appId, String kind);

    /** #41 软删；false = 已删/不存在（上层二次 404，AC-OA-04 先例）。 */
    boolean softDelete(UUID appId, UUID id);

    /** #39/#40 写入面：Service 层合并后的完整目标态覆盖（凭据列只存 env 名或密文）。 */
    boolean updateRow(DataConnection connection);
}
