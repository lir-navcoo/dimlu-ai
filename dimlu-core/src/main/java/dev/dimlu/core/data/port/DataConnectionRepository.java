package dev.dimlu.core.data.port;

import java.util.Optional;
import java.util.UUID;

import dev.dimlu.core.data.domain.DataConnection;

/** data_connections 端口（P4-SPEC-DATA §2.4）：只存引用与声明，不存凭据值。 */
public interface DataConnectionRepository {

    DataConnection insert(DataConnection connection);

    /** 归属(appId)+name 查找（复合唯一索引，uq_conn_app_name）。 */
    Optional<DataConnection> findByAppAndName(UUID appId, String name);

    Optional<DataConnection> findByAppAndId(UUID appId, UUID id);
}
