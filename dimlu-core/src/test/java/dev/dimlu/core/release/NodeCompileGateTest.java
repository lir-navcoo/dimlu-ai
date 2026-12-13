package dev.dimlu.core.release;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.ServerSocket;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;

import dev.dimlu.core.MockCompilerServer;
import dev.dimlu.core.common.api.BusinessException;
import dev.dimlu.core.common.config.DimluProperties;
import dev.dimlu.core.common.json.CanonicalJson;
import dev.dimlu.core.common.json.StructuralValidator;
import dev.dimlu.core.release.infra.NodeCompileGate;
import dev.dimlu.core.release.port.CompileGatePort;

/**
 * NodeCompileGate 单测（P3-SPEC §6.2/§7.2、AC-08/AC-12/§12-4）：
 * happy path、诊断映射 422、fail-closed 三连（不可达/超时/5xx）+ 400、白名单拒绝、
 * structural 先行零 HTTP、响应契约违约 fail-closed、node 响应 hash 字段红线。
 */
class NodeCompileGateTest {

    private MockCompilerServer server;

    @AfterEach
    void tearDown() {
        if (server != null) server.close();
    }

    private NodeCompileGate gate(String baseUrl, int connectMs, int readMs) {
        DimluProperties props = new DimluProperties();
        props.getCompile().setCompilerUrl(baseUrl);
        props.getCompile().setConnectTimeoutMs(connectMs);
        props.getCompile().setReadTimeoutMs(readMs);
        return new NodeCompileGate(new StructuralValidator(), props);
    }

    private static final String OK_RESPONSE = """
            {"ok":true,"irFormat":"application-schema@0.1","compilerVersion":"node-0.1.0","diagnostics":[]}""";

    private static String okResponseWith(String extra) {
        // extra 形如 ,"schemaHash":"deadbeef"——用于红线测试：node 多给 hash 字段也必须被无视
        return OK_RESPONSE.substring(0, OK_RESPONSE.length() - 1) + extra + "}";
    }

    @Test
    void happyPathReturnsCompileResultWithJavaOnlyCanonical() throws Exception {
        server = new MockCompilerServer(MockCompilerServer.json(200, OK_RESPONSE),
                MockCompilerServer.json(200, "{\"status\":\"ok\"}"));
        JsonNode document = MockCompilerServer.loadFixture("page-one.json");
        CompileGatePort.CompileResult r = gate(server.baseUrl(), 1000, 3000).compile(document);

        assertEquals("application-schema@0.1", r.irFormat());
        assertEquals("node-0.1.0", r.compilerVersion());
        assertEquals(CanonicalJson.canonical(document), r.irJson());
        assertEquals(CanonicalJson.sha256Hex(CanonicalJson.canonical(document)), r.schemaHash());
        assertEquals("[]", r.diagnosticsJson());
        assertEquals(CanonicalJson.sha256Hex("[]"), r.diagnosticsDigest());
        assertEquals(java.util.List.of(), r.capabilities());
        // 请求契约（§5.2）：POST body = {"document": <原样文档>}
        JsonNode sent = MockCompilerServer.MAPPER.readTree(server.lastCompileBody);
        assertEquals(document, sent.get("document"));
        assertEquals(1, server.compileHits.get());
    }

    @Test
    void nodeProvidedHashFieldsAreIgnoredCanonicalStaysJavaOnly() throws Exception {
        // 契约红线（§5.2）：node 不得返回 hash；即便返回，Java 也只信 CanonicalJson 自己算的值
        server = new MockCompilerServer(
                MockCompilerServer.json(200, okResponseWith(",\"schemaHash\":\"deadbeef\",\"diagnosticsDigest\":\"beefcafe\"")),
                MockCompilerServer.json(200, "{}"));
        JsonNode document = MockCompilerServer.loadFixture("page-one.json");
        CompileGatePort.CompileResult r = gate(server.baseUrl(), 1000, 3000).compile(document);

        assertEquals(CanonicalJson.sha256Hex(CanonicalJson.canonical(document)), r.schemaHash());
        assertEquals(CanonicalJson.sha256Hex("[]"), r.diagnosticsDigest());
    }

    @Test
    void nonEmptyDiagnosticsMapTo422WithPassthroughMessage() throws Exception {
        server = new MockCompilerServer(MockCompilerServer.json(200, """
                {"ok":false,"irFormat":"application-schema@0.1","compilerVersion":"node-0.1.0",
                 "diagnostics":[{"path":"/pages/0/children/3","code":"state.missing","message":"未知状态 cart"}]}"""),
                MockCompilerServer.json(200, "{}"));
        JsonNode document = MockCompilerServer.loadFixture("page-one.json");

        BusinessException ex = assertThrows(BusinessException.class,
                () -> gate(server.baseUrl(), 1000, 3000).compile(document));
        assertEquals("VALIDATION_FAILED", ex.error().name());
        assertEquals(422, ex.httpStatus());
        @SuppressWarnings("unchecked")
        java.util.List<StructuralValidator.Issue> issues = (java.util.List<StructuralValidator.Issue>) ex.data();
        assertEquals(1, issues.size());
        assertEquals("/pages/0/children/3", issues.get(0).path());
        assertEquals("state.missing", issues.get(0).code());
        assertEquals("未知状态 cart", issues.get(0).message());
    }

    @Test
    void structuralValidationRunsFirstWithoutAnyHttpCall() throws Exception {
        // node 模式 = structural 全集 + 深度全集（§4）：结构不过直接 422，不触达 node
        server = new MockCompilerServer(MockCompilerServer.json(200, OK_RESPONSE),
                MockCompilerServer.json(200, "{\"status\":\"ok\"}"));
        BusinessException ex = assertThrows(BusinessException.class,
                () -> gate(server.baseUrl(), 1000, 3000).compile(MockCompilerServer.MAPPER.createObjectNode()));
        assertEquals("VALIDATION_FAILED", ex.error().name());
        assertEquals(422, ex.httpStatus());
        assertEquals(0, server.compileHits.get());
    }

    @Test
    void unreachableCompilerFailsClosed503() throws Exception {
        int deadPort;
        try (ServerSocket socket = new ServerSocket(0)) {
            deadPort = socket.getLocalPort();
        }
        JsonNode document = MockCompilerServer.loadFixture("page-one.json");
        BusinessException ex = assertThrows(BusinessException.class,
                () -> gate("http://127.0.0.1:" + deadPort, 1000, 3000).compile(document));
        assertCompileGateUnavailable(ex);
    }

    @Test
    void readTimeoutFailsClosed503WithoutRetry() throws Exception {
        server = new MockCompilerServer(exchange -> {
            try { Thread.sleep(1500); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); }
            MockCompilerServer.respond(exchange, 200, OK_RESPONSE);
        }, MockCompilerServer.json(200, "{\"status\":\"ok\"}"));
        JsonNode document = MockCompilerServer.loadFixture("page-one.json");

        long start = System.nanoTime();
        BusinessException ex = assertThrows(BusinessException.class,
                () -> gate(server.baseUrl(), 1000, 300).compile(document));
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;
        assertCompileGateUnavailable(ex);
        // 无自动重试（§7.2）：仅 1 次请求；读超时先于 3s 预算生效
        assertEquals(1, server.compileHits.get());
        assertTrue(elapsedMs < 5000, "timeout should fail fast, took " + elapsedMs + "ms");
    }

    @Test
    void serverError5xxFailsClosed503() throws Exception {
        server = new MockCompilerServer(MockCompilerServer.json(500, "{\"ok\":false,\"error\":\"internal\"}"),
                MockCompilerServer.json(200, "{\"status\":\"ok\"}"));
        JsonNode document = MockCompilerServer.loadFixture("page-one.json");
        BusinessException ex = assertThrows(BusinessException.class,
                () -> gate(server.baseUrl(), 1000, 3000).compile(document));
        assertCompileGateUnavailable(ex);
        assertEquals(1, server.compileHits.get());
    }

    @Test
    void server4xxAlsoFailsClosed503() throws Exception {
        // §6.2：非 200（含 400 形状非法 / 413 超限）统一 fail-closed，绝不降级
        server = new MockCompilerServer(MockCompilerServer.json(400, "{\"ok\":false,\"error\":\"bad shape\"}"),
                MockCompilerServer.json(200, "{\"status\":\"ok\"}"));
        JsonNode document = MockCompilerServer.loadFixture("page-one.json");
        BusinessException ex = assertThrows(BusinessException.class,
                () -> gate(server.baseUrl(), 1000, 3000).compile(document));
        assertCompileGateUnavailable(ex);
    }

    @Test
    void compilerVersionOutsideWhitelistFailsClosed503() throws Exception {
        // 版本锚定纪律（§12-4）：声明版本不在 {structural-0.1.0, node-0.1.0} → 按不可用处理
        server = new MockCompilerServer(MockCompilerServer.json(200, """
                {"ok":true,"irFormat":"application-schema@0.1","compilerVersion":"node-9.9.9","diagnostics":[]}"""),
                MockCompilerServer.json(200, "{\"status\":\"ok\"}"));
        JsonNode document = MockCompilerServer.loadFixture("page-one.json");
        BusinessException ex = assertThrows(BusinessException.class,
                () -> gate(server.baseUrl(), 1000, 3000).compile(document));
        assertCompileGateUnavailable(ex);
    }

    @Test
    void contractViolationsFailClosed503() throws Exception {
        JsonNode document = MockCompilerServer.loadFixture("page-one.json");
        // ① diagnostics 缺失（形状非法）
        try (MockCompilerServer s = new MockCompilerServer(MockCompilerServer.json(200,
                "{\"ok\":true,\"irFormat\":\"application-schema@0.1\",\"compilerVersion\":\"node-0.1.0\"}"),
                MockCompilerServer.json(200, "{}"))) {
            BusinessException ex = assertThrows(BusinessException.class,
                    () -> gate(s.baseUrl(), 1000, 3000).compile(document));
            assertCompileGateUnavailable(ex);
        }
        // ② irFormat 缺失
        try (MockCompilerServer s = new MockCompilerServer(MockCompilerServer.json(200,
                "{\"ok\":true,\"compilerVersion\":\"node-0.1.0\",\"diagnostics\":[]}"),
                MockCompilerServer.json(200, "{}"))) {
            BusinessException ex = assertThrows(BusinessException.class,
                    () -> gate(s.baseUrl(), 1000, 3000).compile(document));
            assertCompileGateUnavailable(ex);
        }
        // ③ ok=false 且诊断为空（§5.2 ok == (diagnostics 为空)）
        try (MockCompilerServer s = new MockCompilerServer(MockCompilerServer.json(200,
                "{\"ok\":false,\"irFormat\":\"application-schema@0.1\",\"compilerVersion\":\"node-0.1.0\",\"diagnostics\":[]}"),
                MockCompilerServer.json(200, "{}"))) {
            BusinessException ex = assertThrows(BusinessException.class,
                    () -> gate(s.baseUrl(), 1000, 3000).compile(document));
            assertCompileGateUnavailable(ex);
        }
        // ④ 200 但体不是 JSON 对象
        try (MockCompilerServer s = new MockCompilerServer(MockCompilerServer.json(200, "not-json"),
                MockCompilerServer.json(200, "{}"))) {
            BusinessException ex = assertThrows(BusinessException.class,
                    () -> gate(s.baseUrl(), 1000, 3000).compile(document));
            assertCompileGateUnavailable(ex);
        }
    }

    private static void assertCompileGateUnavailable(BusinessException ex) {
        assertEquals("COMPILE_GATE_UNAVAILABLE", ex.error().name());
        assertEquals(503, ex.httpStatus());
        assertEquals(Map.of(), ex.data());
    }
}
