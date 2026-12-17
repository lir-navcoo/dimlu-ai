package dev.dimlu.core.data;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import dev.dimlu.core.Fakes;
import dev.dimlu.core.app.domain.App;
import dev.dimlu.core.common.api.GlobalExceptionHandler;
import dev.dimlu.core.common.config.AuthModeGuard;
import dev.dimlu.core.common.config.DimluProperties;
import dev.dimlu.core.common.context.TenantContext;
import dev.dimlu.core.data.api.DataRowController;
import dev.dimlu.core.data.application.DataModelResolver;
import dev.dimlu.core.data.application.DataRowValidator;
import dev.dimlu.core.data.application.DataRowService;
import dev.dimlu.core.data.domain.DataConnection;
import dev.dimlu.core.data.port.DataConnectionRepository;
import dev.dimlu.core.data.port.DataRowRepository.Filter;

/**
 * 数据行 CRUD 契约（P4-SPEC-DATA §4.2 #22-26 / AC-DA-03/04/05）：
 * 已发布模型才收数据、字段白名单、ETag CAS、软删重试安全、filter/sort 显式失败。
 */
class DataRowApiTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final UUID TENANT = UUID.randomUUID();
    private static final UUID USER = UUID.randomUUID();
    private static final UUID APP = UUID.randomUUID();

    private DataFakes.FakeRows rows;
    private MockMvc mvc;
    private MockMvc envMvc;

    @BeforeEach
    void setUp() throws Exception {
        rows = new DataFakes.FakeRows();
        var apps = new Fakes.FakeApps();
        apps.data.put(APP, new App(APP, TENANT, "data-demo", "数据演示", "active", 0, 0, 1));
        DataFakes.FakeDocuments documents = new DataFakes.FakeDocuments();
        documents.document = document();
        DataModelResolver resolver = new DataModelResolver(documents, new dev.dimlu.core.data.application.DataSchemaValidator(),
                new FakeConnections());
        DataRowService service = new DataRowService(rows, resolver, new DataRowValidator(), apps);
        mvc = MockMvcBuilders.standaloneSetup(new DataRowController(service, jwtGuard(), Fakes.envRoleAuthorizer()))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        envMvc = MockMvcBuilders.standaloneSetup(new DataRowController(service, envGuard(), Fakes.envRoleAuthorizer()))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        TenantContext.set(TENANT, USER, "req-data");
    }

    private static AuthModeGuard jwtGuard() {
        DimluProperties props = new DimluProperties();
        props.getAuth().setMode("jwt");
        props.getAuth().setJwtSecret("0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef");
        return new AuthModeGuard(props);
    }

    private static AuthModeGuard envGuard() {
        DimluProperties props = new DimluProperties();
        props.setTenantId(TENANT);
        props.setUserId(USER);
        props.getAuth().setMode("env");
        return new AuthModeGuard(props);
    }

    private static JsonNode document() throws Exception {
        return MAPPER.readTree("""
                {"schemaVersion":"0.1.0","extensions":{
                  "dimlu:dataModels":{"schemaVersion":"0.1.0","models":[
                    {"id":"orders","title":"订单","primary":"id","fields":[
                      {"id":"name","type":"string","required":true},
                      {"id":"amount","type":"number"},
                      {"id":"status","type":"string","enum":["new","paid"]}]},
                    {"id":"otherModel","title":"另一模型","primary":"id","fields":[
                      {"id":"name","type":"string"}]}]},
                  "dimlu:connections":{"schemaVersion":"0.1.0","connections":[],"queries":{}}}}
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
        // C5 管理面方法：行级 API 测试不触达，空实现
        @Override public java.util.List<DataConnection> listByApp(UUID appId, String kind, long o, int l) {
            return java.util.List.of();
        }
        @Override public long countByApp(UUID appId, String kind) { return 0; }
        @Override public boolean softDelete(UUID appId, UUID id) { return false; }
        @Override public boolean updateRow(DataConnection c) { return false; }
    }

    private String create(String body) throws Exception {
        return mvc.perform(post("/api/v1/apps/{app}/data/orders", APP)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
    }

    @Test
    void createListsGetsPatchesAndDeletesWithCas() throws Exception {
        String created = create("{\"data\":{\"name\":\"A\",\"amount\":12.5,\"status\":\"new\"}}");
        JsonNode c = MAPPER.readTree(created).get("data");
        UUID rowId = UUID.fromString(c.get("id").asText());
        assertThat(c.get("version").asInt()).isEqualTo(1);
        assertThat(c.get("createdAt").asText()).isNotEmpty();

        mvc.perform(get("/api/v1/apps/{app}/data/orders", APP)
                        .param("filter", "name:eq:A").param("sort", "amount:desc"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.items[0].data.name").value("A"));

        String got = mvc.perform(get("/api/v1/apps/{app}/data/orders/{row}", APP, rowId))
                .andExpect(status().isOk())
                .andReturn().getResponse().getHeader("ETag");
        assertThat(got).isEqualTo("\"v1\"");

        mvc.perform(patch("/api/v1/apps/{app}/data/orders/{row}", APP, rowId)
                        .header("If-Match", "\"v1\"").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"data\":{\"name\":\"B\",\"amount\":20,\"status\":\"paid\"}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.version").value(2));

        // 过期 If-Match -> 409 + currentVersion，不自动覆盖（AC-DA-05）
        mvc.perform(patch("/api/v1/apps/{app}/data/orders/{row}", APP, rowId)
                        .header("If-Match", "\"v1\"").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"data\":{\"name\":\"C\"}}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REVISION_CONFLICT"))
                .andExpect(jsonPath("$.data.currentVersion").value(2));

        mvc.perform(delete("/api/v1/apps/{app}/data/orders/{row}", APP, rowId))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.id").value(rowId.toString()));
        mvc.perform(delete("/api/v1/apps/{app}/data/orders/{row}", APP, rowId))
                .andExpect(status().isNotFound());
    }

    @Test
    void undeclaredFieldAndUnpublishedModelAreRejected() throws Exception {
        mvc.perform(post("/api/v1/apps/{app}/data/orders", APP).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"data\":{\"name\":\"A\",\"secret\":\"x\"}}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("DATA_QUERY_INVALID"));
        mvc.perform(post("/api/v1/apps/{app}/data/ghost", APP).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"data\":{\"name\":\"A\"}}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.data.issues[0].code").value("dataModel.missing"));
    }

    @Test
    void invalidFilterAndSortFailExplicitly() throws Exception {
        create("{\"data\":{\"name\":\"A\",\"amount\":1}}");
        mvc.perform(get("/api/v1/apps/{app}/data/orders", APP).param("filter", "ghost:eq:A"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/apps/{app}/data/orders", APP).param("filter", "amount:contains:1"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/apps/{app}/data/orders", APP).param("sort", "name:sideways"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/apps/{app}/data/orders", APP).param("limit", "101"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void keyStateIsHiddenByC7GateAndEnvModeDataPlaneUnavailable() throws Exception {
        // env 模式数据面不可用（§4.1）；C7 key 态 404 由 ApiKeyOpenApiGateTest 覆盖
        envMvc.perform(get("/api/v1/apps/{app}/data/orders", APP))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    /** QA-2 P1-1/P1-2 定向回归：非数字 gt -> 400；跨模型 delete -> 404；正常 gt/delete 不回归。 */
    @Test
    void numericGtAndCrossModelDeleteRegressions() throws Exception {
        JsonNode c = MAPPER.readTree(create("{\"data\":{\"name\":\"alpha\",\"amount\":12.5}}")).get("data");
        UUID rowId = UUID.fromString(c.get("id").asText());

        mvc.perform(get("/api/v1/apps/{app}/data/orders", APP).param("filter", "amount:gt:not-a-number"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(get("/api/v1/apps/{app}/data/orders", APP).param("filter", "amount:gt:1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1));

        mvc.perform(delete("/api/v1/apps/{app}/data/otherModel/{row}", APP, rowId))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
        // 行未被误删
        mvc.perform(get("/api/v1/apps/{app}/data/orders/{row}", APP, rowId)).andExpect(status().isOk());
        // 正常模型删除回归
        mvc.perform(delete("/api/v1/apps/{app}/data/orders/{row}", APP, rowId)).andExpect(status().isOk());
    }

    /**
     * sort 数值序（P4-SPEC-DATA §4.2 活规格澄清 2026-12-17，QA F-1 P1 补签）：
     * number 字段按声明 type 走 ::numeric 数值序（文本序是缺陷语义）；asc/desc 一律 NULLS LAST；
     * string 字段文本序不回归。
     */
    @Test
    void numericFieldSortsByValueWithNullsLastAndStringSortUnchanged() throws Exception {
        create("{\"data\":{\"name\":\"big\",\"amount\":100.5}}");
        create("{\"data\":{\"name\":\"neg\",\"amount\":-2.5}}");
        create("{\"data\":{\"name\":\"one\",\"amount\":1}}");
        create("{\"data\":{\"name\":\"noAmount\"}}");

        mvc.perform(get("/api/v1/apps/{app}/data/orders", APP).param("sort", "amount:desc"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(4))
                // NULLS LAST：null 沉底（缺陷形态 desc=[null,...] 已修）
                .andExpect(jsonPath("$.data.items[0].data.name").value("big"))
                .andExpect(jsonPath("$.data.items[1].data.amount").value(1))
                .andExpect(jsonPath("$.data.items[2].data.amount").value(-2.5))
                .andExpect(jsonPath("$.data.items[3].data.name").value("noAmount"));
        mvc.perform(get("/api/v1/apps/{app}/data/orders", APP).param("sort", "amount:asc"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].data.amount").value(-2.5))
                .andExpect(jsonPath("$.data.items[1].data.amount").value(1))
                .andExpect(jsonPath("$.data.items[2].data.amount").value(100.5))
                .andExpect(jsonPath("$.data.items[3].data.name").value("noAmount"));
        // string 字段不回归：文本序（'big' < 'neg' < 'noAmount' < 'one'）
        mvc.perform(get("/api/v1/apps/{app}/data/orders", APP).param("sort", "name:desc"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].data.name").value("one"))
                .andExpect(jsonPath("$.data.items[1].data.name").value("noAmount"))
                .andExpect(jsonPath("$.data.items[2].data.name").value("neg"))
                .andExpect(jsonPath("$.data.items[3].data.name").value("big"));
    }

    @Test
    void filterEnumAndSizeLimitsAreEnforced() throws Exception {
        mvc.perform(post("/api/v1/apps/{app}/data/orders", APP).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"data\":{\"name\":\"A\",\"status\":\"bogus\"}}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("DATA_QUERY_INVALID"));
        String huge = "x".repeat(9000);
        mvc.perform(post("/api/v1/apps/{app}/data/orders", APP).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"data\":{\"name\":\"" + huge + "\"}}"))
                .andExpect(status().isUnprocessableEntity());
    }
}
