package dev.dimlu.core.common.vault;

/**
 * 凭据解密/加密失败（P4-SPEC-INTEGRATION §15.5）：分类为 credential_decrypt；
 * 消息不含密文、明文、密钥与 AAD 值。调用方映射：
 * <ul>
 * <li>#27/执行器/notifyWebhook：503 STORAGE_UNSUPPORTED / run 失败指名 credential_decrypt；</li>
 * <li>#42 测试：200 {ok:false, reason:"credential_decrypt"}。</li>
 * </ul>
 * 不入错误码表（§0.2 零新增裁定）。
 */
public class CredentialDecryptException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public CredentialDecryptException(String message) {
        super(message);
    }
}
