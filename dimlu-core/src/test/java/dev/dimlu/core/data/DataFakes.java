package dev.dimlu.core.data;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import dev.dimlu.core.data.domain.DataRow;
import dev.dimlu.core.data.port.ActiveReleaseDocumentPort;
import dev.dimlu.core.data.port.DataRowRepository;
import dev.dimlu.core.data.port.DataRowRepository.Filter;

/** C2 测试用内存端口：data_rows 语义与真实 SQL 一致（CAS、软删、filter 白名单由服务层保证）。 */
public final class DataFakes {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private DataFakes() {}

    public static class FakeRows implements DataRowRepository {
        public final List<DataRow> data = new ArrayList<>();

        @Override public synchronized DataRow insert(DataRow row) { data.add(row); return row; }

        @Override public Optional<DataRow> findById(UUID appId, UUID rowId) {
            return data.stream().filter(r -> r.id().equals(rowId) && r.appId().equals(appId)
                    && r.deletedAt() == null).findFirst();
        }

        @Override public List<DataRow> findPage(UUID appId, String modelId, List<Filter> filters,
                                                String sortField, boolean sortDesc, int limit, long offset) {
            Comparator<DataRow> cmp = Comparator.comparing(r -> field(r, sortField));
            if (sortDesc) cmp = cmp.reversed();
            return data.stream()
                    .filter(r -> r.appId().equals(appId) && r.modelId().equals(modelId) && r.deletedAt() == null)
                    .filter(r -> matches(r, filters))
                    .sorted(cmp)
                    .skip(offset).limit(limit).toList();
        }

        @Override public long count(UUID appId, String modelId, List<Filter> filters) {
            return data.stream().filter(r -> r.appId().equals(appId) && r.modelId().equals(modelId)
                    && r.deletedAt() == null && matches(r, filters)).count();
        }

        @Override public synchronized boolean casUpdate(UUID appId, UUID rowId, long expectedVersion, String json) {
            Optional<DataRow> found = findById(appId, rowId);
            if (found.isEmpty() || found.get().version() != expectedVersion) return false;
            data.remove(found.get());
            DataRow r = found.get();
            data.add(new DataRow(r.id(), r.appId(), r.modelId(), json, expectedVersion + 1,
                    r.createdAt(), java.time.Instant.now(), null));
            return true;
        }

        @Override public synchronized boolean softDelete(UUID appId, UUID rowId) {
            Optional<DataRow> found = findById(appId, rowId);
            if (found.isEmpty()) return false;
            data.remove(found.get());
            DataRow r = found.get();
            data.add(new DataRow(r.id(), r.appId(), r.modelId(), r.dataJson(), r.version(),
                    r.createdAt(), java.time.Instant.now(), java.time.Instant.now()));
            return true;
        }

        private static String field(DataRow row, String field) {
            try {
                JsonNode n = MAPPER.readTree(row.dataJson()).get(field);
                return n == null ? "" : n.asText();
            } catch (Exception e) {
                return "";
            }
        }

        private static boolean matches(DataRow row, List<Filter> filters) {
            for (Filter f : filters) {
                String actual = field(row, f.field());
                boolean ok = switch (f.op()) {
                    case EQ -> actual.equals(f.value());
                    case CONTAINS -> actual.contains(f.value());
                    case GT -> {
                        try { yield Double.parseDouble(actual) > Double.parseDouble(f.value()); }
                        catch (NumberFormatException e) { yield false; }
                    }
                };
                if (!ok) return false;
            }
            return true;
        }
    }

    /** 当前 active release 的 document 桩：含 dimlu:dataModels / dimlu:connections 声明。 */
    public static class FakeDocuments implements ActiveReleaseDocumentPort {
        public JsonNode document;

        @Override public JsonNode currentDocument(UUID appId) { return document; }

        @Override public JsonNode documentOfRelease(UUID appId, UUID releaseId) { return document; }
    }
}
