package dev.dimlu.core.data.infra;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Repository;

import dev.dimlu.core.data.domain.DataRow;
import dev.dimlu.core.data.port.DataRowRepository;
import dev.dimlu.core.data.port.DataRowRepository.Filter;

/** data_rows 端口实现：DO <-> 领域对象；tenant 条件由拦截器注入，app_id 显式携带（E09）。 */
@Repository
public class DataRowRepositoryImpl implements DataRowRepository {

    private final DataRowMapper mapper;

    public DataRowRepositoryImpl(DataRowMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public DataRow insert(DataRow row) {
        DataRowDo d = new DataRowDo();
        d.setId(row.id());
        d.setAppId(row.appId());
        d.setModelId(row.modelId());
        d.setData(row.dataJson());
        d.setVersion(row.version());
        d.setCreatedAt(row.createdAt());
        d.setUpdatedAt(row.updatedAt());
        mapper.insert(d);
        return row;
    }

    @Override
    public Optional<DataRow> findById(UUID appId, UUID rowId) {
        return Optional.ofNullable(mapper.selectByAppAndId(appId, rowId)).map(DataRowRepositoryImpl::toDomain);
    }

    @Override
    public List<DataRow> findPage(UUID appId, String modelId, List<Filter> filters,
                                  String sortField, boolean sortDesc, int limit, long offset) {
        String sort = sortField == null || sortField.isBlank() ? "created_at" : sortField;
        return mapper.selectPage(appId, modelId, filters, sort, sortDesc, limit, offset)
                .stream().map(DataRowRepositoryImpl::toDomain).toList();
    }

    @Override
    public long count(UUID appId, String modelId, List<Filter> filters) {
        return mapper.countPage(appId, modelId, filters);
    }

    @Override
    public boolean casUpdate(UUID appId, UUID rowId, long expectedVersion, String dataJson) {
        return mapper.casUpdate(appId, rowId, expectedVersion, dataJson) == 1;
    }

    @Override
    public boolean softDelete(UUID appId, UUID rowId) {
        return mapper.softDelete(appId, rowId) == 1;
    }

    private static DataRow toDomain(DataRowDo d) {
        return new DataRow(d.getId(), d.getAppId(), d.getModelId(), d.getData(), d.getVersion(),
                d.getCreatedAt(), d.getUpdatedAt(), d.getDeletedAt());
    }
}
