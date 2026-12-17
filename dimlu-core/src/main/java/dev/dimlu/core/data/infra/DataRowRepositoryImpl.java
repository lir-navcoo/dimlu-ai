package dev.dimlu.core.data.infra;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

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
                                  String sortField, boolean sortDesc, boolean sortNumeric, int limit, long offset) {
        String sort = sortField == null || sortField.isBlank() ? "created_at" : sortField;
        return mapper.selectPage(appId, modelId, filters, sort, sortDesc, sortNumeric, limit, offset)
                .stream().map(DataRowRepositoryImpl::toDomain).toList();
    }

    @Override
    public long count(UUID appId, String modelId, List<Filter> filters) {
        return mapper.countPage(appId, modelId, filters);
    }

    /** #43：Cursor 流读（try-with-resources 保证关闭；回调异常即终止并关闭，§4.3 不缓存全量）。 */
    @Override
    public void streamAll(UUID appId, String modelId, List<Filter> filters,
                          String sortField, boolean sortDesc, boolean sortNumeric, Consumer<DataRow> consumer) {
        String sort = sortField == null || sortField.isBlank() ? "created_at" : sortField;
        try (var cursor = mapper.streamExport(appId, modelId, filters, sort, sortDesc, sortNumeric)) {
            for (DataRowDo d : cursor) {
                consumer.accept(toDomain(d));
            }
        } catch (java.io.IOException streamClosed) {
            // Cursor 关闭路径的受检 IO 信号（流读被终止）：按资源已静止处理，不伪装成功也不上抛
            throw new IllegalStateException("export stream closed abnormally", streamClosed);
        }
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
