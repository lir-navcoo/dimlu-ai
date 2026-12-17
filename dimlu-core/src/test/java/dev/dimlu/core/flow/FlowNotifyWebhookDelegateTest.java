package dev.dimlu.core.flow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import org.flowable.common.engine.api.delegate.Expression;
import org.flowable.engine.delegate.DelegateExecution;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpServer;

import dev.dimlu.core.common.config.DimluProperties;
import dev.dimlu.core.common.vault.CredentialVault;
import dev.dimlu.core.data.application.ConnectionCredentialResolver;
import dev.dimlu.core.data.application.DataModelResolver;
import dev.dimlu.core.data.application.HttpOutboundClient;
import dev.dimlu.core.data.domain.DataConnection;
import dev.dimlu.core.flow.engine.FlowNotifyWebhookDelegate;
import dev.dimlu.core.flow.engine.FlowStepSupport;

/**
 * notifyWebhook 全链（P4-SPEC-INTEGRATION §4，AC-INT-07/08/09/20）：
 * POST 固定形态（Content-Type application/json + 凭据认证头）、加密列凭据双轨解密消费、
 * allowlist 空 = 全拒、非 2xx = run 失败、失败分类进 lastError 不含凭据/host（E16）、
 * body ≤16KB 运行期兜底、成功摘要 {httpStatus} 入流程变量（响应体丢弃）、at-most-once 无重试。
 */
class FlowNotifyWebhookDelegateTest {

    private static final String TENANT = "11111111-1111-1111-1111-111111111111";
    private static final UUID APP = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final String CONN_REF = "ops-hook";
    private static final String MASTER_KEY = "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=";

    private DelegateExecution execution;
    private HttpServer server;
    private int port;
    private final List<Map<String, Object>> received = new CopyOnWriteArrayList<>();
    private int respondStatus = 200;
    private DataConnection connection;
    private DataModelResolver resolver;
    private CredentialVault vault;

    @BeforeEach
    void setUp() throws Exception {
        execution = mock(DelegateExecution.class);
        when(execution.getProcessInstanceId()).thenReturn("proc-1");
        when(execution.getTenantId()).thenReturn(TENANT);
        when(execution.getVariable(FlowStepSupport.VAR_FLOW_ID)).thenReturn("f1");
        when(execution.getVariable(FlowStepSupport.VAR_APP_ID)).thenReturn(APP.toString());
        when(execution.getVariable(FlowStepSupport.VAR_TRIGGER)).thenReturn("{\"orderId\":\"o-9\"}");

        server = HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/hooks/order-created", exchange -> {
            byte[] body = exchange.getRequestBody().readAllBytes();
            received.add(Map.of(
                    "method", exchange.getRequestMethod(),
                    "contentType", exchange.getRequestHeaders().getFirst("Content-Type") == null ? ""
                            : exchange.getRequestHeaders().getFirst("Content-Type"),
                    "authorization", exchange.getRequestHeaders().getFirst("Authorization") == null ? ""
                            : exchange.getRequestHeaders().getFirst("Authorization"),
                    "apiKey", exchange.getRequestHeaders().getFirst("X-Api-Key") == null ? ""
                            : exchange.getRequestHeaders().getFirst("X-Api-Key"),
                    "body", new String(body, java.nio.charset.StandardCharsets.UTF_8),
                    "path", exchange.getRequestURI().getPath()));
            byte[] big = new byte[200 * 1024]; // 响应 200KB：>64KB 丢弃不存
            java.util.Arrays.fill(big, (byte) 'x');
            exchange.sendResponseHeaders(respondStatus, big.length);
            try (var out = exchange.getResponseBody()) {
                out.write(big);
            }
        });
        server.start();
        port = server.getAddress().getPort();

        DimluProperties props = new DimluProperties();
        props.getCredentials().setMasterKey(MASTER_KEY);
        vault = new CredentialVault(props);
        resolver = mock(DataModelResolver.class);
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    private static Expression expression(String json) {
        Expression e = mock(Expression.class);
        when(e.getValue(any())).thenReturn(json);
        return e;
    }

    private FlowNotifyWebhookDelegate delegate(String allowlist) {
        DimluProperties props = new DimluProperties();
        props.getData().setHttpAllowlist(allowlist);
        FlowNotifyWebhookDelegate d = new FlowNotifyWebhookDelegate(resolver,
                new ConnectionCredentialResolver(vault),
                new HttpOutboundClient(new dev.dimlu.core.common.config.DataModeGuard(props)));
        try {
            var field = FlowNotifyWebhookDelegate.class.getDeclaredField("stepJson");
            field.setAccessible(true);
            field.set(d, expression("{\"mode\":\"notifyWebhook\",\"flowId\":\"f1\",\"step\":"
                    + "{\"id\":\"s5\",\"type\":\"notifyWebhook\",\"connectionId\":\"" + CONN_REF + "\","
                    + "\"pathTemplate\":\"/hooks/order-created\","
                    + "\"params\":{\"id\":{\"$path\":\"$trigger.orderId\"}},"
                    + "\"body\":{\"orderId\":{\"$path\":\"$trigger.orderId\"},\"source\":\"dimlu-flow\"}}}"));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        return d;
    }

    private void givenEncryptedConnection() {
        String cipher = vault.encrypt("hook-secret", TENANT, APP.toString(), CONN_REF);
        connection = new DataConnection(UUID.randomUUID(), APP, "ops-hook", "http",
                "http://127.0.0.1:" + port, null, cipher, null, null, null, null);
        when(resolver.connection(any(), any())).thenReturn(connection);
    }

    // ---- AC-INT-07：合法声明 → POST + 认证头 + 2xx 成功 + 响应体丢弃 ----

    @Test
    void notifyWebhookPostsJsonWithCredentialHeaderAndKeepsHttpStatusOnly() {
        givenEncryptedConnection();
        delegate("127.0.0.1").execute(execution);
        assertThat(received).hasSize(1);
        Map<String, Object> call = received.get(0);
        assertThat(call.get("method")).isEqualTo("POST");
        assertThat(call.get("contentType")).isEqualTo("application/json");
        assertThat(call.get("path")).isEqualTo("/hooks/order-created");
        // 凭据值不以 Bearer 前缀开头 → X-Api-Key（C2 N-5 解析规则）
        assertThat(call.get("apiKey")).isEqualTo("hook-secret");
        // body 叶子 $path 解析 + 字面量混排
        assertThat((String) call.get("body")).contains("\"orderId\":\"o-9\"").contains("\"source\":\"dimlu-flow\"");
        // :param URL 编码绑定进 path（此处无占位符，pathTemplate 原样）
        // 成功摘要 {httpStatus} 入流程变量；响应体（200KB）丢弃不存
        org.mockito.ArgumentCaptor<String> summary =
                org.mockito.ArgumentCaptor.forClass(String.class);
        verify(execution).setVariable(org.mockito.ArgumentMatchers.eq("steps_s5"), summary.capture());
        assertThat(summary.getValue()).contains("httpStatus").contains("200");
        assertThat(summary.getValue()).doesNotContain("xxxx");
        // lastError 未写（成功路径）
        verify(execution, org.mockito.Mockito.never())
                .setVariable(org.mockito.ArgumentMatchers.eq(FlowStepSupport.VAR_LAST_ERROR), any());
    }

    @Test
    void bearerPrefixedCredentialGoesToAuthorizationHeader() {
        String cipher = vault.encrypt("Bearer real-token", TENANT, APP.toString(), CONN_REF);
        connection = new DataConnection(UUID.randomUUID(), APP, "ops-hook", "http",
                "http://127.0.0.1:" + port, null, cipher, null, null, null, null);
        when(resolver.connection(any(), any())).thenReturn(connection);
        delegate("127.0.0.1").execute(execution);
        assertThat(received.get(0).get("authorization")).isEqualTo("Bearer real-token");
        assertThat(received.get(0).get("apiKey")).isEqualTo("");
    }

    // ---- AC-INT-08：allowlist 外 / kind≠http / 凭据缺失 / 非 2xx → run 失败指名分类 ----

    @Test
    void emptyAllowlistDeniesWithoutNetworkCall() {
        givenEncryptedConnection();
        assertThatThrownBy(() -> delegate("").execute(execution))
                .isInstanceOf(FlowStepSupport.FlowStepException.class)
                .hasMessageContaining("allowlist_denied").hasMessageContaining("s5");
        assertThat(received).isEmpty();
        verify(execution, org.mockito.Mockito.atLeastOnce())
                .setVariable(org.mockito.ArgumentMatchers.eq(FlowStepSupport.VAR_LAST_ERROR),
                        org.mockito.ArgumentMatchers.contains("allowlist_denied"));
    }

    @Test
    void nonHttpConnectionKindFailsTheRun() {
        connection = new DataConnection(UUID.randomUUID(), APP, "pg", "postgres",
                "jdbc:postgresql://127.0.0.1:1/x", "DIMLU_C2_X", null, null, null, null, null);
        when(resolver.connection(any(), any())).thenReturn(connection);
        assertThatThrownBy(() -> delegate("127.0.0.1").execute(execution))
                .isInstanceOf(FlowStepSupport.FlowStepException.class)
                .hasMessageContaining("kind http");
    }

    @Test
    void missingConnectionFailsTheRunWithDeclarationReference() {
        when(resolver.connection(any(), any())).thenThrow(
                dev.dimlu.core.data.application.DataModelResolver.issue(
                        "/connectionId", "connection.missing", "connection not declared: " + CONN_REF));
        assertThatThrownBy(() -> delegate("127.0.0.1").execute(execution))
                .isInstanceOf(FlowStepSupport.FlowStepException.class)
                .hasMessageContaining("connection.missing").hasMessageContaining(CONN_REF);
    }

    @Test
    void missingEnvCredentialFailsWithClassificationOnly() {
        connection = new DataConnection(UUID.randomUUID(), APP, "ops-hook", "http",
                "http://127.0.0.1:" + port, "DIMLU_C2_NOT_SET_ANYWHERE", null, null, null, null, null);
        when(resolver.connection(any(), any())).thenReturn(connection);
        assertThatThrownBy(() -> delegate("127.0.0.1").execute(execution))
                .isInstanceOf(FlowStepSupport.FlowStepException.class)
                .hasMessageContaining("credential_missing")
                // 分类消息不含 env 值（值不存在），也不含 host
                .hasMessageNotContaining("127.0.0.1");
        assertThat(received).isEmpty();
    }

    @Test
    void non2xxResponseFailsTheRunWithStatusOnly() {
        givenEncryptedConnection();
        respondStatus = 500;
        assertThatThrownBy(() -> delegate("127.0.0.1").execute(execution))
                .isInstanceOf(FlowStepSupport.FlowStepException.class)
                .hasMessageContaining("httpStatus=500");
        // 失败明细不携带响应体全文（E16）
        verify(execution, org.mockito.Mockito.atLeastOnce())
                .setVariable(org.mockito.ArgumentMatchers.eq(FlowStepSupport.VAR_LAST_ERROR),
                        org.mockito.ArgumentMatchers.contains("httpStatus=500"));
    }

    // ---- body ≤16KB 运行期兜底（§4.2 预算）----

    @Test
    void oversizedBodyFailsTheRunBeforeNetworkCall() {
        givenEncryptedConnection();
        String big = "y".repeat(20 * 1024);
        Expression e = expression("{\"mode\":\"notifyWebhook\",\"step\":{\"id\":\"s6\","
                + "\"type\":\"notifyWebhook\",\"connectionId\":\"" + CONN_REF + "\","
                + "\"pathTemplate\":\"/hooks/order-created\","
                + "\"body\":{\"pad\":\"" + big + "\"}}}");
        FlowNotifyWebhookDelegate d = delegate("");
        try {
            var field = FlowNotifyWebhookDelegate.class.getDeclaredField("stepJson");
            field.setAccessible(true);
            field.set(d, e);
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
        assertThatThrownBy(() -> d.execute(execution))
                .isInstanceOf(FlowStepSupport.FlowStepException.class)
                .hasMessageContaining("16384");
        assertThat(received).isEmpty();
    }
}
