package dev.dimlu.core.data;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import dev.dimlu.core.Fakes;
import dev.dimlu.core.app.domain.App;
import dev.dimlu.core.common.api.BusinessException;
import dev.dimlu.core.common.config.DataModeGuard;
import dev.dimlu.core.common.config.DimluProperties;
import dev.dimlu.core.common.config.AuthModeGuard;
import dev.dimlu.core.data.application.DataModelResolver;
import dev.dimlu.core.data.application.DataQueryService;
import dev.dimlu.core.data.application.DataRowService;
import dev.dimlu.core.data.application.DataRowValidator;
import dev.dimlu.core.data.application.DataSchemaValidator;
import dev.dimlu.core.data.application.HttpQueryExecutor;
import dev.dimlu.core.data.application.SqlTemplateExecutor;
import dev.dimlu.core.data.application.ConnectionCredentialResolver;
import dev.dimlu.core.data.domain.DataConnection;
import dev.dimlu.core.data.port.DataConnectionRepository;
import dev.dimlu.core.common.vault.CredentialVault;

/**
 * 统一查询 #27 与执行期防护（P4-SPEC-DATA §4.3/§8 / AC-DA-06/07）：
 * model/sql/http 三来源形状、1000 行截断标记、SQL 模板注入防护（禁 ${}/多语句/DDL/DML）、
 * HTTP host allowlist 默认全拒（SSRF）、凭据 env 缺失时查询期 fail-fast。
 */
class DataQueryTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final UUID TENANT = UUID.randomUUID();
    private static final UUID USER = UUID.randomUUID();
    private static final UUID APP = UUID.randomUUID();

    private DataQueryService service;
    private DataFakes.FakeRows rows;
    private SqlTemplateExecutor sql;

    @BeforeEach
    void setUp() throws Exception {
        rows = new DataFakes.FakeRows();
        var apps = new Fakes.FakeApps();
        apps.data.put(APP, new App(APP, TENANT, "data-query", "数据查询", "active", 0, 0, 1));
        DataFakes.FakeDocuments documents = new DataFakes.FakeDocuments();
        documents.document = document();
        DataModelResolver resolver = new DataModelResolver(documents, new DataSchemaValidator(),
                new FakeConnections());
        DataRowService rowService = new DataRowService(rows, resolver, new DataRowValidator(), apps);
        sql = new SqlTemplateExecutor();
        DimluProperties vaultProps = new DimluProperties();
        vaultProps.getCredentials().setMasterKey(
                "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY="); // 测试固定主密钥（base64，非生产值）
        service = new DataQueryService(resolver, documents, rowService, sql,
                new HttpQueryExecutor(dataGuard("")), apps,
                new ConnectionCredentialResolver(new CredentialVault(vaultProps))); // allowlist 空 = 全拒
        dev.dimlu.core.common.context.TenantContext.set(TENANT, USER, "req-query");
    }

    private static DataModeGuard dataGuard(String allowlist) {
        DimluProperties props = new DimluProperties();
        props.getData().setHttpAllowlist(allowlist);
        return new DataModeGuard(props);
    }

    private static JsonNode document() throws Exception {
        return MAPPER.readTree("""
                {"schemaVersion":"0.1.0","extensions":{
                  "dimlu:dataModels":{"schemaVersion":"0.1.0","models":[
                    {"id":"orders","title":"订单","primary":"id","fields":[
                      {"id":"name","type":"string"},{"id":"amount","type":"number"}]}]},
                  "dimlu:connections":{"schemaVersion":"0.1.0",
                    "connections":[
                      {"id":"pg1","name":"pg","kind":"postgres","endpoint":"jdbc:postgresql://127.0.0.1:1/x","credentialEnv":"DIMLU_C2_TEST_PG"},
                      {"id":"web1","name":"web","kind":"http","endpoint":"http://example.invalid","credentialEnv":"DIMLU_C2_TEST_HTTP"}],
                    "queries":{
                      "ordersFeed":{"kind":"model","modelId":"orders","limit":1000},
                      "pgOrders":{"kind":"sql","connectionId":"pg1","template":"SELECT name, amount FROM orders WHERE name = :name","params":{"name":"n1"}},
                      "httpUsers":{"kind":"http","connectionId":"web1","method":"GET","pathTemplate":"/users/:id","params":{"id":"1"}}
                    }}}}
                """);
    }

    private static final class FakeConnections implements DataConnectionRepository {
        @Override public DataConnection insert(DataConnection c) { return c; }
        @Override public java.util.Optional<DataConnection> findByAppAndName(UUID appId, String name) {
            return java.util.Optional.empty();
        }
        @Override public java.util.Optional<DataConnection> findByAppAndId(UUID appId, UUID id) {
            return java.util.Optional.empty();
        }
        // C5 管理面方法：#27 查询链不触达，空实现（存在性由上述点查承担）
        @Override public java.util.List<DataConnection> listByApp(UUID appId, String kind, long o, int l) {
            return java.util.List.of();
        }
        @Override public long countByApp(UUID appId, String kind) { return 0; }
        @Override public boolean softDelete(UUID appId, UUID id) { return false; }
        @Override public boolean updateRow(DataConnection c) { return false; }
    }

    private void seed(int count) {
        for (int i = 0; i < count; i++) {
            rows.insert(new dev.dimlu.core.data.domain.DataRow(UUID.randomUUID(), APP, "orders",
                    "{\"name\":\"n" + i + "\",\"amount\":" + i + "}", 1L, Instant.now(), Instant.now(), null));
        }
    }

    @Test
    void modelQueryReturnsUniformShapeAndTruncationFlag() {
        seed(3);
        var result = service.query(APP, "ordersFeed", MAPPER.createObjectNode());
        assertThat(result.source()).isEqualTo("model");
        assertThat(result.rows()).hasSize(3);
        assertThat(result.total()).isEqualTo(3L);
        assertThat(result.truncated()).isFalse();

        rows.data.clear();
        seed(DataQueryService.MAX_ROWS + 5);
        var capped = service.query(APP, "ordersFeed", MAPPER.createObjectNode());
        assertThat(capped.rows()).hasSize(1000);
        assertThat(capped.truncated()).isTrue();
    }

    @Test
    void sqlTemplateRejectsInjectionPatternsBeforeExecution() {
        for (String bad : List.of(
                "SELECT ${evil} FROM orders",
                "SELECT 1; DROP TABLE orders",
                "DELETE FROM orders",
                "UPDATE orders SET name = :name",
                "CREATE TABLE t (id int)",
                "not a select at all")) {
            assertThatThrownBy(() -> SqlTemplateExecutor.validateTemplate(bad))
                    .isInstanceOf(BusinessException.class)
                    .satisfies(e -> assertThat(((BusinessException) e).error().name())
                            .isEqualTo("DATA_QUERY_INVALID"));
        }
        assertThat(SqlTemplateExecutor.validateTemplate("SELECT name FROM orders WHERE name = :name"))
                .contains(":name");
    }

    @Test
    void sqlCredentialMissingFailsFastAtQueryTime() {
        // DIMLU_C2_TEST_PG 未配置 -> 查询期 422/503 指名字段，不启动连接（AC-DA-08）
        // C5 双轨后凭据缺失由 ConnectionCredentialResolver 查询期 fail-fast（AC-DA-08 语义不变）
        assertThatThrownBy(() -> sql.execute("SELECT name FROM orders WHERE name = :name",
                MAPPER.readTree("{\"name\":\"n1\"}"), () -> "", "jdbc:postgresql://127.0.0.1:1/x", "pg1"))
                .isInstanceOf(BusinessException.class)
                .satisfies(e -> assertThat(((BusinessException) e).data().toString()).contains("pg1"));
    }

    @Test
    void httpHostAllowlistDefaultsToDenyAllWithoutNetworkCall() {
        assertThatThrownBy(() -> service.query(APP, "httpUsers", MAPPER.readTree("{\"id\":\"1\"}")))
                .isInstanceOf(BusinessException.class)
                .satisfies(e -> assertThat(((BusinessException) e).data().toString()).contains("query.ssrf"));
    }

    @Test
    void pathTemplateParamsAreUrlEncoded() throws Exception {
        String bound = HttpQueryExecutor.bindPath("/users/:id/details",
                MAPPER.readTree("{\"id\":\"a b/c\"}"));
        assertThat(bound).isEqualTo("/users/a+b%2Fc/details");
    }

    @Test
    void crossTenantQueryReturnsNotFound() {
        dev.dimlu.core.common.context.TenantContext.clear();
        dev.dimlu.core.common.context.TenantContext.set(UUID.randomUUID(), UUID.randomUUID(), "req-other");
        assertThatThrownBy(() -> service.query(APP, "ordersFeed", MAPPER.createObjectNode()))
                .isInstanceOf(BusinessException.class)
                .satisfies(e -> assertThat(((BusinessException) e).error().name()).isEqualTo("NOT_FOUND"));
    }

    @Test
    void unknownTransportIsRejected() {
        assertThatThrownBy(() -> service.query(APP, "ghost", MAPPER.createObjectNode()))
                .isInstanceOf(BusinessException.class)
                .satisfies(e -> assertThat(((BusinessException) e).data().toString()).contains("connection.missing"));
    }
}
