package dev.dimlu.core.data.application;

import java.util.UUID;

import org.springframework.stereotype.Component;

import dev.dimlu.core.common.context.TenantContext;
import dev.dimlu.core.common.vault.CredentialDecryptException;
import dev.dimlu.core.common.vault.CredentialMissingException;
import dev.dimlu.core.common.vault.CredentialVault;
import dev.dimlu.core.data.domain.DataConnection;

/**
 * 连接凭据双轨解析（P4-SPEC-INTEGRATION §15.3，AC-INT-17）：
 * credential_env 非空 = env 模式（读进程内 env，C2 语义）；credential_cipher 非空 = 加密模式
 * （CredentialVault 服务端解密，AAD 绑定 tenant|app|connection）。DB CHECK 保证每行单来源，
 * 本组件按行内模式分流、无优先级歧义。凭据值只在调用方内存瞬时存在，不入日志/变量/响应（E16）。
 *
 * <p>消费点（解密只发生在这三处，§15.5）：#42 探针、#27 执行器、notifyWebhook delegate。
 * 失败语义由调用方按消费面映射（{@link CredentialMissingException}/
 * {@link CredentialDecryptException}，见各异常 javadoc）。
 */
@Component
public class ConnectionCredentialResolver {

    private final CredentialVault vault;

    public ConnectionCredentialResolver(CredentialVault vault) {
        this.vault = vault;
    }

    /**
     * 解析连接凭据明文。
     * @param connectionRef 连接引用 id（物理行 = 连接 uuid 字符串；bundle 声明行 = 声明 id，
     *                      仅作 AAD 与 fail-fast 指名，加密行恒为物理行）
     */
    public String resolve(UUID appId, DataConnection connection, String connectionRef) {
        if (connection.credentialEnv() != null && !connection.credentialEnv().isBlank()) {
            String value = System.getenv(connection.credentialEnv());
            if (value == null || value.isBlank()) {
                throw new CredentialMissingException(connection.credentialEnv());
            }
            return value;
        }
        if (connection.credentialCipher() != null && !connection.credentialCipher().isBlank()) {
            UUID tenantId = TenantContext.tenantId();
            return vault.decrypt(connection.credentialCipher(),
                    String.valueOf(tenantId), String.valueOf(appId), connectionRef);
        }
        // DB CHECK（ck_conn_cred_exclusive）恒保证恰一非空；走到这里即约束被绕过/数据异常
        throw new CredentialMissingException("(none)");
    }
}
