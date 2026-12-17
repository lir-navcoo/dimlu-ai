package dev.dimlu.core.common.vault;
// SECURITY-WAIVER E16/E07: 主密钥与明文凭据不入日志/异常消息/响应（P4-SPEC-INTEGRATION §15.5）；
// 本类是连接凭据加密的唯一实现（AES-256-GCM，JDK JCA 零新依赖）。

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.regex.Pattern;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import dev.dimlu.core.common.config.DimluProperties;

/**
 * 凭据加密保管库（P4-SPEC-INTEGRATION §15 补签契约，AC-INT-15..20）：
 * <ul>
 * <li>算法 AES-256-GCM：随机 12 字节 nonce + 128 位 auth tag，密文格式
 * {@code v1.<nonce_b64>.<ciphertext_b64>}（v1 为格式版本前缀；只有 v1，无 v2 消费者）。</li>
 * <li>AAD 绑定行身份 {@code <tenantId>|<appId>|<connectionId>}：密文跨行挪用在解密时必败
 * （tamper = fail，AC-INT-19）。</li>
 * <li>主密钥 {@code DIMLU_C2_CREDENTIALS_MASTER_KEY}：32 字节 base64（44 字符）或 hex（64 字符）
 * 严格解析；缺失/非法/长度不足 = 启动失败并指名字段与期望格式（§15.1，E18）。</li>
 * <li>双钥窗口（§15.6）：轮换期间旧钥设 {@code DIMLU_C2_CREDENTIALS_MASTER_KEY_PREVIOUS}，
 * 解密按 当前 → previous 顺序回退；加密恒用当前主密钥。</li>
 * </ul>
 * 失败语义：解密失败（密文损坏/AAD 不匹配/密钥不匹配）抛 {@link CredentialDecryptException}，
 * 由调用方映射 503 STORAGE_UNSUPPORTED + credential_decrypt 分类（不入错误码表）。
 */
@Component
public class CredentialVault {

    private static final Logger log = LoggerFactory.getLogger(CredentialVault.class);

    /** 密文格式版本前缀（§15.2；当前只有 v1，无 v2 解析消费者即不实现）。 */
    public static final String CIPHER_VERSION = "v1";

    private static final int KEY_BYTES = 32;
    private static final int NONCE_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final Pattern HEX_64 = Pattern.compile("^[0-9a-fA-F]{64}$");
    private static final Pattern BASE64_44 = Pattern.compile("^[A-Za-z0-9+/]{43}=$");
    private static final Pattern CIPHER_SHAPE =
            // nonce 12 字节 base64 = 恰 16 字符无填充；密文段（含 tag）长度可变，可有 padding
            Pattern.compile("^v1\\.[A-Za-z0-9+/]{16}\\.[A-Za-z0-9+/]+={0,2}$");

    private final SecretKey currentKey;
    private final SecretKey previousKey;
    private final SecureRandom random = new SecureRandom();

    /** 启动 fail-fast（E18）：主密钥缺失/非法/长度不足直接终止启动，指名字段与期望格式。 */
    public CredentialVault(DimluProperties props) {
        this.currentKey = parseMasterKey(props == null || props.getCredentials() == null
                ? "" : props.getCredentials().getMasterKey(), false);
        String previousRaw = props == null || props.getCredentials() == null
                ? "" : props.getCredentials().getMasterKeyPrevious();
        this.previousKey = previousRaw == null || previousRaw.isBlank()
                ? null : parseMasterKey(previousRaw.trim(), true);
        // 指纹 = SHA-256 前 8 hex（密钥关联用，非密钥材料；E16 不入明文）
        log.info("credential_vault_ready a256gcm key_source=env dual_key_window={} current_fp={} previous_fp={}",
                previousKey != null, fingerprint(currentKey),
                previousKey == null ? "-" : fingerprint(previousKey));
    }

    private static String fingerprint(SecretKey key) {
        try {
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256").digest(key.getEncoded());
            StringBuilder sb = new StringBuilder(8);
            for (int i = 0; i < 4; i++) sb.append(String.format("%02x", digest[i]));
            return sb.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            return "-";
        }
    }

    /** 严格解析（§15.1）：hex 64 或 base64 44（32 字节）；不兜底、异常不回显输入内容。 */
    private static SecretKey parseMasterKey(String raw, boolean previous) {
        String trimmed = raw == null ? "" : raw.trim();
        String field = previous ? "DIMLU_C2_CREDENTIALS_MASTER_KEY_PREVIOUS" : "DIMLU_C2_CREDENTIALS_MASTER_KEY";
        if (trimmed.isEmpty()) {
            throw new IllegalStateException(field + " 缺失：连接凭据加密需要 32 字节主密钥"
                    + "（期望格式：base64 44 字符或 hex 64 字符，如 openssl rand -base64 32 生成）");
        }
        byte[] key = null;
        if (HEX_64.matcher(trimmed).matches()) {
            key = new byte[KEY_BYTES];
            for (int i = 0; i < KEY_BYTES; i++) {
                key[i] = (byte) Integer.parseInt(trimmed.substring(i * 2, i * 2 + 2), 16);
            }
        } else if (BASE64_44.matcher(trimmed).matches()) {
            try {
                byte[] decoded = Base64.getDecoder().decode(trimmed);
                if (decoded.length == KEY_BYTES) key = decoded;
            } catch (IllegalArgumentException bad) {
                key = null; // 形状匹配但解码失败 = 格式非法，统一走指名失败
            }
        }
        if (key == null) {
            throw new IllegalStateException(field + " 格式非法：期望 32 字节主密钥"
                    + "（base64 44 字符或 hex 64 字符），实际值解析失败或长度不足 32 字节");
        }
        return new SecretKeySpec(key, "AES");
    }

    /**
     * 明文加密落列（#39/#40 写入面，§15.4）：明文只在本方法内存瞬时存在，调用方拿到密文后
     * 立即丢弃引用；无缓存、无落盘、无日志。
     */
    public String encrypt(String plaintext, String tenantId, String appId, String connectionId) {
        try {
            byte[] nonce = new byte[NONCE_BYTES];
            random.nextBytes(nonce);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, currentKey, new GCMParameterSpec(TAG_BITS, nonce));
            cipher.updateAAD(aad(tenantId, appId, connectionId));
            byte[] sealed = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            return CIPHER_VERSION + "." + Base64.getEncoder().encodeToString(nonce)
                    + "." + Base64.getEncoder().encodeToString(sealed);
        } catch (java.security.GeneralSecurityException e) {
            // 只记异常类型；密钥/明文/AAD 值不入日志（E16）
            log.error("credential_encrypt_failed cause={}", e.getClass().getSimpleName());
            throw new CredentialDecryptException("credential encryption failed");
        }
    }

    /**
     * 密文解密（§15.3 双轨：credential_cipher 非空行的唯一读取路径）：当前钥失败时回退
     * previous 钥（§15.6 轮换窗口）；全部失败抛 {@link CredentialDecryptException}（不产出明文）。
     */
    public String decrypt(String cipherText, String tenantId, String appId, String connectionId) {
        if (cipherText == null || !CIPHER_SHAPE.matcher(cipherText).matches()) {
            throw new CredentialDecryptException("credential cipher malformed");
        }
        String[] parts = cipherText.split("\\.", 3);
        byte[] nonce;
        byte[] sealed;
        try {
            nonce = Base64.getDecoder().decode(parts[1]);
            sealed = Base64.getDecoder().decode(parts[2]);
        } catch (IllegalArgumentException bad) {
            throw new CredentialDecryptException("credential cipher malformed");
        }
        if (nonce.length != NONCE_BYTES) {
            throw new CredentialDecryptException("credential cipher malformed");
        }
        CredentialDecryptException last = null;
        for (SecretKey key : new SecretKey[]{currentKey, previousKey}) {
            if (key == null) continue;
            try {
                Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
                cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, nonce));
                cipher.updateAAD(aad(tenantId, appId, connectionId));
                return new String(cipher.doFinal(sealed), StandardCharsets.UTF_8);
            } catch (java.security.GeneralSecurityException e) {
                // 跨行密文替换（AAD 不匹配）/密钥不匹配/密文损坏统一走此分支（AC-INT-19）
                last = new CredentialDecryptException("credential decrypt failed");
            }
        }
        throw last == null ? new CredentialDecryptException("credential decrypt failed") : last;
    }

    /** AAD = 行身份三元组（§15.2）：密文与 (tenant, app, connection) 强绑定。 */
    private static byte[] aad(String tenantId, String appId, String connectionId) {
        return (tenantId + "|" + appId + "|" + connectionId).getBytes(StandardCharsets.UTF_8);
    }
}
