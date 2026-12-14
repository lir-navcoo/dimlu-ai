package dev.dimlu.core.data.infra;

import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Repository;

import dev.dimlu.core.data.domain.DataConnection;
import dev.dimlu.core.data.port.DataConnectionRepository;

/** data_connections 端口实现：只承载声明，凭据值永不落库（P4-SPEC-DATA §2.4）。 */
@Repository
public class DataConnectionRepositoryImpl implements DataConnectionRepository {

    private final DataConnectionMapper mapper;

    public DataConnectionRepositoryImpl(DataConnectionMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public DataConnection insert(DataConnection connection) {
        DataConnectionDo d = new DataConnectionDo();
        d.setId(connection.id());
        d.setAppId(connection.appId());
        d.setName(connection.name());
        d.setKind(connection.kind());
        d.setEndpoint(connection.endpoint());
        d.setCredentialEnv(connection.credentialEnv());
        d.setCreatedBy(connection.createdBy());
        d.setCreatedAt(connection.createdAt());
        d.setUpdatedAt(connection.updatedAt());
        mapper.insert(d);
        return connection;
    }

    @Override
    public Optional<DataConnection> findByAppAndName(UUID appId, String name) {
        return Optional.ofNullable(mapper.selectByAppAndName(appId, name))
                .map(DataConnectionRepositoryImpl::toDomain);
    }

    @Override
    public Optional<DataConnection> findByAppAndId(UUID appId, UUID id) {
        return Optional.ofNullable(mapper.selectByAppAndId(appId, id))
                .map(DataConnectionRepositoryImpl::toDomain);
    }

    private static DataConnection toDomain(DataConnectionDo d) {
        return new DataConnection(d.getId(), d.getAppId(), d.getName(), d.getKind(), d.getEndpoint(),
                d.getCredentialEnv(), d.getCreatedBy(), d.getCreatedAt(), d.getUpdatedAt(), d.getDeletedAt());
    }
}
