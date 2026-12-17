package dev.dimlu.core.data.infra;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Repository;

import dev.dimlu.core.data.domain.DataConnection;
import dev.dimlu.core.data.port.DataConnectionRepository;

/** data_connections 端口实现：只承载声明与密文，明文凭据永不落库（P4-SPEC-DATA §2.4/C5 §15）。 */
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
        d.setCredentialCipher(connection.credentialCipher());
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

    @Override
    public List<DataConnection> listByApp(UUID appId, String kind, long offset, int limit) {
        return mapper.selectPageByApp(appId, kind, offset, limit).stream()
                .map(DataConnectionRepositoryImpl::toDomain).toList();
    }

    @Override
    public long countByApp(UUID appId, String kind) {
        return mapper.countByApp(appId, kind);
    }

    @Override
    public boolean softDelete(UUID appId, UUID id) {
        return mapper.softDeleteById(appId, id) > 0;
    }

    @Override
    public boolean updateRow(DataConnection connection) {
        return mapper.updateRow(connection.appId(), connection.id(), connection.name(),
                connection.kind(), connection.endpoint(), connection.credentialEnv(),
                connection.credentialCipher()) > 0;
    }

    private static DataConnection toDomain(DataConnectionDo d) {
        return new DataConnection(d.getId(), d.getAppId(), d.getName(), d.getKind(), d.getEndpoint(),
                d.getCredentialEnv(), d.getCredentialCipher(), d.getCreatedBy(),
                d.getCreatedAt(), d.getUpdatedAt(), d.getDeletedAt());
    }
}
