package dev.dimlu.core.common.vault;

/**
 * 凭据缺失（env 双轨的 env 模式，§15.3）：env 引用名指向的环境变量未设置/为空。
 * 消息只含 env 引用名不含值（E16）。调用方映射：
 * <ul>
 * <li>#27 查询链：422 issue connection.missing（C2 既有语义逐字节不变，AC-INT-17）；</li>
 * <li>#42 测试：200 {ok:false, reason:"credential_missing"}；</li>
 * <li>notifyWebhook：run 失败指名 credential_missing 分类（§4.4）。</li>
 * </ul>
 */
public class CredentialMissingException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /** env 引用名（^DIMLU_C2_[A-Z0-9_]+$，只含名称，值永不出现）。 */
    private final String credentialEnv;

    public CredentialMissingException(String credentialEnv) {
        super("credential env not set: " + credentialEnv);
        this.credentialEnv = credentialEnv;
    }

    public String credentialEnv() {
        return credentialEnv;
    }
}
