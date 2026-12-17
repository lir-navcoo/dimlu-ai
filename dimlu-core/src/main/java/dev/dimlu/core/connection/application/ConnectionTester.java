package dev.dimlu.core.connection.application;

import java.util.UUID;

import org.springframework.stereotype.Component;

import dev.dimlu.core.common.vault.CredentialDecryptException;
import dev.dimlu.core.common.vault.CredentialMissingException;
import dev.dimlu.core.data.application.ConnectionCredentialResolver;
import dev.dimlu.core.data.application.HttpOutboundClient;
import dev.dimlu.core.data.application.SqlTemplateExecutor;
import dev.dimlu.core.data.domain.DataConnection;

/**
 * 连接测试探针（P4-SPEC-INTEGRATION §5.2 #42，细则 3/4）：
 * <b>只测已存连接</b>（按 id，Controller 构造上拒绝内联 endpoint——防开放 SSRF 探针面，AC-INT-06）。
 * postgres：探针 SELECT 1（3s 超时）；http：HEAD 携带凭据（真实探测 = 凭据正确性的诚实边界）。
 * 响应 200 {ok, reason?, latencyMs}；reason 只含分类不含 host/凭据/SQL 值（E16）；
 * 测试动作不落审计、不改变连接状态（幂等只读语义）。
 */
@Component
public class ConnectionTester {

    public record TestResult(boolean ok, String reason, long latencyMs) {}

    private final ConnectionCredentialResolver credentials;
    private final SqlTemplateExecutor sql;
    private final HttpOutboundClient outbound;

    public ConnectionTester(ConnectionCredentialResolver credentials, SqlTemplateExecutor sql,
                            HttpOutboundClient outbound) {
        this.credentials = credentials;
        this.sql = sql;
        this.outbound = outbound;
    }

    public TestResult test(UUID appId, DataConnection connection) {
        long start = System.nanoTime();
        String reason = probe(appId, connection);
        long latencyMs = (System.nanoTime() - start) / 1_000_000;
        return new TestResult(reason == null, reason, latencyMs);
    }

    /** null = 成功；否则返回分类（credential_missing/credential_decrypt/allowlist_denied/timeout/unreachable）。 */
    private String probe(UUID appId, DataConnection connection) {
        String connectionRef = connection.id() == null ? connection.name() : connection.id().toString();
        String credential;
        try {
            credential = credentials.resolve(appId, connection, connectionRef);
        } catch (CredentialMissingException e) {
            return "credential_missing";
        } catch (CredentialDecryptException e) {
            return "credential_decrypt";
        }
        try {
            if ("postgres".equals(connection.kind())) {
                // 探针 SELECT 1：复用既有执行器安全域（白名单/绑定/3s），结果行丢弃
                sql.execute("SELECT 1", null, () -> credential, connection.endpoint(), connectionRef);
                return null;
            }
            HttpOutboundClient.Outcome outcome = outbound.probe(connection.endpoint(), credential);
            if (!outcome.ok()) {
                return switch (outcome.reason()) {
                    case ALLOWLIST_DENIED -> "allowlist_denied";
                    case TIMEOUT -> "timeout";
                    case UNREACHABLE -> "unreachable";
                };
            }
            // 非 2xx = 端点可达但拒绝（探测语义按不可用归类，不含状态码细节）
            return outcome.httpStatus() != null && outcome.httpStatus() >= 200 && outcome.httpStatus() < 300
                    ? null : "unreachable";
        } catch (Exception e) {
            // 执行器异常（不可达/模板/连接失败）统一归类；只记类型不记值（E16）
            return "unreachable";
        }
    }
}
