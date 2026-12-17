package dev.dimlu.core.data;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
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
import dev.dimlu.core.data.application.DataCsvEncoder;
import dev.dimlu.core.data.application.DataExportService;
import dev.dimlu.core.data.application.DataModelResolver;
import dev.dimlu.core.data.application.DataRowValidator;
import dev.dimlu.core.data.application.DataRowService;
import dev.dimlu.core.data.domain.DataConnection;
import dev.dimlu.core.data.domain.DataRow;
import dev.dimlu.core.data.port.DataConnectionRepository;
import dev.dimlu.core.data.port.DataRowRepository.Filter;

/**
 * 导出端点 #43 契约（P4-SPEC-CONSOLE §4.3 / AC-CN-17..21）：
 * 预检超限 422 不流半截、viewer 403、CSV 转义五类（=/+/-/@/Tab）+ RFC 4180、
 * total 头核对、软删行排除、分页参数 400、env/key 态 404。
 */
class DataRowExportApiTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final UUID TENANT = UUID.randomUUID();
    private static final UUID USER = UUID.randomUUID();
    private static final UUID APP = UUID.randomUUID();
    private static final byte[] BOM = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};

    private DataFakes.FakeRows rows;
    private MockMvc mvc;
    private MockMvc viewerMvc;
    private MockMvc envMvc;

    @BeforeEach
    void setUp() throws Exception {
        rows = new DataFakes.FakeRows();
        var apps = new Fakes.FakeApps();
        apps.data.put(APP, new App(APP, TENANT, "export-demo", "导出演示", "active", 0, 0, 1));
        DataFakes.FakeDocuments documents = new DataFakes.FakeDocuments();
        documents.document = document();
        DataModelResolver resolver = new DataModelResolver(documents,
                new dev.dimlu.core.data.application.DataSchemaValidator(), new FakeConnections());
        DataRowService service = new DataRowService(rows, resolver, new DataRowValidator(), apps);
        DataExportService exportService = new DataExportService(rows, resolver, apps);
        mvc = MockMvcBuilders.standaloneSetup(
                        new DataRowController(service, exportService, jwtGuard(), Fakes.envRoleAuthorizer()))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        viewerMvc = MockMvcBuilders.standaloneSetup(
                        new DataRowController(service, exportService, jwtGuard(), Fakes.jwtRoleAuthorizer(Fakes.noMemberships())))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        envMvc = MockMvcBuilders.standaloneSetup(
                        new DataRowController(service, exportService, envGuard(), Fakes.envRoleAuthorizer()))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        TenantContext.set(TENANT, USER, "req-export");
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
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
                      {"id":"amount","type":"number"}]}]},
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
        @Override public java.util.List<DataConnection> listByApp(UUID appId, String kind, long o, int l) {
            return java.util.List.of();
        }
        @Override public long countByApp(UUID appId, String kind) { return 0; }
        @Override public boolean softDelete(UUID appId, UUID id) { return false; }
        @Override public boolean updateRow(DataConnection c) { return false; }
    }

    private void insertRow(String name, String amount, Instant deletedAt) {
        String json = "{\"name\":" + MAPPER.valueToTree(name) + ",\"amount\":" + amount + "}";
        rows.data.add(new DataRow(UUID.randomUUID(), APP, "orders", json, 1L,
                Instant.parse("2026-12-17T01:00:00Z"), Instant.parse("2026-12-17T02:00:00Z"), deletedAt));
    }

    private MvcResult export(String modelId) throws Exception {
        return mvc.perform(get("/api/v1/apps/{app}/data/{model}/export", APP, modelId))
                .andExpect(status().isOk()).andReturn();
    }

    private static String csvBody(MvcResult result) {
        return new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
    }

    /** 正常导出全链：BOM、列集（声明序 + id/createdAt/updatedAt）、total 头、软删行排除（AC-CN-19/20）。 */
    @Test
    void exportsCsvWithDeclaredColumnsTotalHeaderAndSoftDeleteExclusion() throws Exception {
        insertRow("B 开头的普通值", "12.5", null);
        insertRow("=cmd('| /C calc')", "20", null);
        insertRow("软删行", "30", Instant.now());

        MvcResult result = export("orders");
        var response = result.getResponse();
        assertThat(response.getContentType()).contains("text/csv");
        assertThat(response.getHeader("Content-Disposition")).matches(
                "attachment; filename=\"orders-\\d{8}\\.csv\"");
        // total 头 = 预检计数（软删行不计入）：下载方核对行数一致性的唯一凭据
        assertThat(response.getHeader("X-Dimlu-Export-Total")).isEqualTo("2");

        String body = csvBody(result);
        byte[] bytes = response.getContentAsByteArray();
        assertThat(bytes[0]).isEqualTo(BOM[0]);
        assertThat(bytes[1]).isEqualTo(BOM[1]);
        assertThat(bytes[2]).isEqualTo(BOM[2]);
        // BOM 解码为 U+FEFF；剥离后首行 = 列集（声明字段序 + id/createdAt/updatedAt）
        assertThat(body.charAt(0)).isEqualTo('\uFEFF');
        String stripped = body.substring(1);
        assertThat(stripped.lines().findFirst().orElseThrow())
                .isEqualTo("name,amount,id,createdAt,updatedAt");
        assertThat(body).contains("B 开头的普通值");
        assertThat(body).doesNotContain("软删行");
        // 行数（不含表头）与 total 头一致
        assertThat(stripped.lines().count() - 1).isEqualTo(2);
    }

    /** CSV 注入转义五类（AC-CN-19）：=/+/-/@/Tab 前缀加 '；RFC 4180 引号/逗号/换行。 */
    @Test
    void formulaInjectionPrefixesAndRfc4180AreEscapedServerSide() throws Exception {
        insertRow("=SUM(A1:A2)", "1", null);
        insertRow("+8613800000000", "2", null);
        insertRow("-2.5", "3", null);
        insertRow("@username", "4", null);
        insertRow("\tprefix-tab", "5", null);
        insertRow("a,\"quoted\",c", "6", null);
        insertRow("line1\nline2", "7", null);
        insertRow("B200-normal", "8", null);

        String body = csvBody(export("orders"));
        assertThat(body).contains("'=SUM(A1:A2)");
        assertThat(body).contains("'+8613800000000");
        assertThat(body).contains("'-2.5");
        assertThat(body).contains("'@username");
        assertThat(body).contains("'\tprefix-tab");
        assertThat(body).contains("\"a,\"\"quoted\"\",c\"");
        assertThat(body).contains("\"line1\nline2\"");
        // 非 OWASP 前缀的普通值不加 '（不误伤：字母 B 开头原样）
        assertThat(body).contains("B200-normal");
    }

    /** 超限预检拒绝（AC-CN-17）：422 EXPORT_LIMIT_EXCEEDED {limit,total}，无任何 CSV 字节写出。 */
    @Test
    void overLimitPrecheckRejectsWithoutStreamingPartialFile() throws Exception {
        for (int i = 0; i < 50_001; i++) {
            insertRow("row-" + i, "1", null);
        }
        mvc.perform(get("/api/v1/apps/{app}/data/{model}/export", APP, "orders"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("EXPORT_LIMIT_EXCEEDED"))
                .andExpect(jsonPath("$.data.limit").value(50_000))
                .andExpect(jsonPath("$.data.total").value(50_001));
        // 上限内边界回归：50,000 行整可通过预检
        rows.data.remove(rows.data.size() - 1);
        assertThat(rows.count(APP, "orders", java.util.List.<Filter>of())).isEqualTo(50_000);
        export("orders");
    }

    /** 权限（AC-CN-18）：viewer 请求导出 403 FORBIDDEN{permission:'data:export'}（矩阵 editor+）。 */
    @Test
    void viewerIsForbiddenFromExport() throws Exception {
        TenantContext.set(TENANT, USER, "viewer", "req-viewer");
        viewerMvc.perform(get("/api/v1/apps/{app}/data/{model}/export", APP, "orders"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"))
                .andExpect(jsonPath("$.data.permission").value("data:export"));
    }

    /** 边界：分页参数出现即 400（导出 = 全量语义）；草稿态模型 422；非法 filter 400；env 404。 */
    @Test
    void paginationParamsDraftModelAndInvalidFilterAreRejectedExplicitly() throws Exception {
        insertRow("A", "1", null);
        mvc.perform(get("/api/v1/apps/{app}/data/{model}/export", APP, "orders")
                        .param("page", "1"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/apps/{app}/data/{model}/export", APP, "orders")
                        .param("limit", "20"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/apps/{app}/data/{model}/export", APP, "ghost"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("DATA_QUERY_INVALID"));
        mvc.perform(get("/api/v1/apps/{app}/data/{model}/export", APP, "orders")
                        .param("filter", "ghost:eq:x"))
                .andExpect(status().isBadRequest());
        envMvc.perform(get("/api/v1/apps/{app}/data/{model}/export", APP, "orders"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    /** #43 导出 sort 继承数值序（活规格澄清自动继承）：amount:desc 数值序 + null 沉底。 */
    @Test
    void exportSortInheritsNumericOrdering() throws Exception {
        insertRow("a", "100.5", null);
        insertRow("b", "-2.5", null);
        insertRow("c", "1", null);
        insertRow("d", "null", null); // 显式 JSON null -> SQL NULL -> NULLS LAST 沉底

        MvcResult result = mvc.perform(get("/api/v1/apps/{app}/data/{model}/export", APP, "orders")
                        .param("sort", "amount:desc"))
                .andExpect(status().isOk()).andReturn();
        String body = csvBody(result);
        var names = body.substring(1).lines().skip(1)
                .map(l -> l.split(",", 2)[0]).toList();
        // 数值序：100.5 > 1 > -2.5（-2.5 的注入转义发生在 amount 列：'-2.5）；null 沉底
        assertThat(names).containsExactly("a", "c", "b", "d");
    }

    /** 编码器单测：null/缺失 -> 空串、object/array -> 紧凑 JSON、标量 -> 文本（§4.3 列集细则）。 */
    @Test
    void cellEncodingCoversNullScalarsAndJsonShapes() throws Exception {
        JsonNode node = MAPPER.readTree("{\"a\":[1,2],\"b\":null,\"c\":\"plain\"}");
        assertThat(DataCsvEncoder.encodeCell(null, MAPPER)).isEmpty();
        assertThat(DataCsvEncoder.encodeCell(node.path("x"), MAPPER)).isEmpty();
        assertThat(DataCsvEncoder.encodeCell(node.path("a"), MAPPER)).isEqualTo("\"[1,2]\"");
        assertThat(DataCsvEncoder.encodeCell(node.path("b"), MAPPER)).isEmpty();
        assertThat(DataCsvEncoder.encodeCell(node.path("c"), MAPPER)).isEqualTo("plain");
    }
}
