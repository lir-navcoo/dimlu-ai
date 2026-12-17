// C5 主密钥轮换 runbook（P4-SPEC-INTEGRATION §15.6）：双钥窗口重加密（运维手工、幂等）。
// Java 单文件源码直跑（java 工具链随 dimlu-core 部署存在；PG 驱动复用 dimlu-core.jar classpath，零新依赖）。
//
// 前置（部署侧已完成）：新钥已设 DIMLU_C2_CREDENTIALS_MASTER_KEY、旧钥已设
// DIMLU_C2_CREDENTIALS_MASTER_KEY_PREVIOUS（服务已带双钥重启，§15.6 窗口开启：启动日志
// dual_key_window=true，current_fp/previous_fp 可与本工具输出的 keyFp 对账）。
//
// 行为：遍历加密模式行——能用新钥解密 = 已迁移（幂等跳过）；否则按旧钥解密 -> 按新钥重加密落列。
// 全部成功后由运维移除 ..._PREVIOUS 关窗（脚本不代做）。明文/密钥不打印（E16）。
//
// 用法：
//   java -cp <dimlu-core.jar> scripts/credentials/RotateCredentialsMasterKey.java [--dry-run]
// 环境：DIMLU_C2_CREDENTIALS_MASTER_KEY（新钥）、DIMLU_C2_CREDENTIALS_MASTER_KEY_PREVIOUS（旧钥）、
//       DIMLU_PG_URL（JDBC 或 libpq 串）、可选 DIMLU_PG_USER/DIMLU_PG_PASSWORD。
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.regex.Pattern;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

public class RotateCredentialsMasterKey {

    private static final Pattern HEX_64 = Pattern.compile("^[0-9a-fA-F]{64}$");
    private static final Pattern B64_44 = Pattern.compile("^[A-Za-z0-9+/]{43}=$");
    private static final SecureRandom RANDOM = new SecureRandom();
    private static boolean dryRun = false;
    private static int rotated = 0, already = 0;

    public static void main(String[] args) throws Exception {
        for (String a : args) if ("--dry-run".equals(a)) dryRun = true;
        String newKeyRaw = requireEnv("DIMLU_C2_CREDENTIALS_MASTER_KEY");
        String oldKeyRaw = System.getenv("DIMLU_C2_CREDENTIALS_MASTER_KEY_PREVIOUS"); // 可选：全部行已在新钥时缺省
        SecretKey newKey = parseKey(newKeyRaw, "DIMLU_C2_CREDENTIALS_MASTER_KEY");
        SecretKey oldKey = (oldKeyRaw == null || oldKeyRaw.isBlank())
                ? null : parseKey(oldKeyRaw, "DIMLU_C2_CREDENTIALS_MASTER_KEY_PREVIOUS");
        Connection conn = openConnection();
        List<String[]> rows = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT tenant_id, app_id, id, credential_cipher FROM data_connections "
                        + "WHERE deleted_at IS NULL AND credential_cipher IS NOT NULL ORDER BY created_at, id");
                ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                rows.add(new String[]{rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4)});
            }
        }
        System.out.println("[rotate-credentials] keyFp current=" + fingerprint(newKey)
                + " previous=" + (oldKey == null ? "-" : fingerprint(oldKey))
                + " 加密模式行数: " + rows.size() + (dryRun ? "（dry-run，不写库）" : ""));
        conn.setAutoCommit(false);
        for (String[] row : rows) {
            String tenantId = row[0], appId = row[1], id = row[2], cipherText = row[3];
            String aad = aad(tenantId, appId, id);
            if (decrypt(newKey, cipherText, aad) != null) { already++; continue; } // 幂等：已在新钥
            if (oldKey == null) {
                conn.rollback();
                fail("连接 " + id + " 非新钥加密且 DIMLU_C2_CREDENTIALS_MASTER_KEY_PREVIOUS 未设置"
                        + "（双钥窗口未开启，§15.6）；不能安全重加密，拒绝处理");
            }
            String plain = decrypt(oldKey, cipherText, aad);
            if (plain == null) {
                conn.rollback();
                fail("连接 " + id + " 双钥均解密失败（密文损坏/AAD 不匹配/非窗口密钥）；"
                        + "该连接凭据需管理员手工重录（§15.1）");
            }
            if (dryRun) { System.out.println("[rotate-credentials] dry-run 将重加密: connection=" + id); continue; }
            String reEncrypted = encrypt(newKey, plain, aad);
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE data_connections SET credential_cipher = ?, updated_at = ? "
                            + "WHERE id = CAST(? AS uuid) AND credential_cipher IS NOT NULL")) {
                ps.setString(1, reEncrypted);
                ps.setTimestamp(2, new Timestamp(System.currentTimeMillis()));
                ps.setString(3, id);
                ps.executeUpdate();
            }
            conn.commit(); // 单行单事务：失败即停指名 id（§15.3）
            rotated++;
            System.out.println("[rotate-credentials] 已重加密: connection=" + id);
        }
        conn.setAutoCommit(true);
        conn.close();
        System.out.println("[rotate-credentials] 完成: 重加密 " + rotated + " 行、已在新钥 " + already + " 行。"
                + "确认全部行已在新钥后，移除 DIMLU_C2_CREDENTIALS_MASTER_KEY_PREVIOUS 并重启关窗（§15.6）。");
    }

    // ---- 与 dev.dimlu.core.common.vault.CredentialVault 同语义（格式/AAD/密钥解析逐字对齐）----

    static String encrypt(SecretKey key, String plaintext, String aad) throws Exception {
        byte[] nonce = new byte[12];
        RANDOM.nextBytes(nonce);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(128, nonce));
        cipher.updateAAD(aad.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        byte[] sealed = cipher.doFinal(plaintext.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        return "v1." + Base64.getEncoder().encodeToString(nonce)
                + "." + Base64.getEncoder().encodeToString(sealed);
    }

    static String decrypt(SecretKey key, String cipherText, String aad) {
        String[] parts = cipherText.split("\\.", 3);
        if (parts.length != 3 || !"v1".equals(parts[0])) return null;
        try {
            byte[] nonce = Base64.getDecoder().decode(parts[1]);
            byte[] sealed = Base64.getDecoder().decode(parts[2]);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, nonce));
            cipher.updateAAD(aad.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return new String(cipher.doFinal(sealed), java.nio.charset.StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null; // 密钥不匹配/AAD 不匹配/密文损坏统一 null（不产出半明文）
        }
    }

    static String aad(String tenantId, String appId, String connectionId) {
        return tenantId + "|" + appId + "|" + connectionId;
    }

    static SecretKey parseKey(String raw, String field) {
        String t = raw == null ? "" : raw.trim();
        byte[] key = null;
        if (HEX_64.matcher(t).matches()) {
            key = new byte[32];
            for (int i = 0; i < 32; i++) key[i] = (byte) Integer.parseInt(t.substring(i * 2, i * 2 + 2), 16);
        } else if (B64_44.matcher(t).matches()) {
            byte[] decoded = Base64.getDecoder().decode(t);
            if (decoded.length == 32) key = decoded;
        }
        if (key == null) fail(field + " 格式非法：期望 32 字节（base64 44 字符或 hex 64 字符）");
        return new SecretKeySpec(key, "AES");
    }

    static String fingerprint(SecretKey key) throws Exception {
        byte[] d = java.security.MessageDigest.getInstance("SHA-256").digest(key.getEncoded());
        StringBuilder sb = new StringBuilder(8);
        for (int i = 0; i < 4; i++) sb.append(String.format("%02x", d[i]));
        return sb.toString();
    }

    static Connection openConnection() throws Exception {
        String url = requireEnv("DIMLU_PG_URL");
        String jdbc = toJdbc(url);
        DriverManager.setLoginTimeout(5);
        String user = System.getenv("DIMLU_PG_USER");
        String pass = System.getenv("DIMLU_PG_PASSWORD");
        return (user == null || user.isBlank())
                ? DriverManager.getConnection(jdbc) : DriverManager.getConnection(jdbc, user, pass);
    }

    /** JDBC 直用；libpq/postgresql:// 串转 JDBC（与 SqlTemplateExecutor.jdbcUrl 同规则）。 */
    static String toJdbc(String url) {
        String v = url.trim();
        if (v.startsWith("jdbc:postgresql:")) return v;
        if (v.startsWith("postgresql://") || v.startsWith("postgres://")) {
            try {
                java.net.URI u = java.net.URI.create(v);
                String port = u.getPort() > 0 ? ":" + u.getPort() : ":5432";
                String path = u.getPath() == null || u.getPath().isEmpty() ? "/dimlu" : u.getPath();
                String jdbc = "jdbc:postgresql://" + u.getHost() + port + path;
                String info = u.getUserInfo();
                if (info != null) {
                    String[] parts = info.split(":", 2);
                    jdbc += "?user=" + java.net.URLEncoder.encode(parts[0], java.nio.charset.StandardCharsets.UTF_8);
                    if (parts.length == 2) jdbc += "&password="
                            + java.net.URLEncoder.encode(parts[1], java.nio.charset.StandardCharsets.UTF_8);
                }
                return jdbc;
            } catch (RuntimeException bad) {
                fail("DIMLU_PG_URL 格式非法（JDBC/libpq 均解析失败）");
            }
        }
        return v;
    }

    static String requireEnv(String name) {
        String v = System.getenv(name);
        if (v == null || v.isBlank()) fail(name + " 未设置（轮换期必填；窗口未开启？见 §15.6）");
        return v;
    }

    static void fail(String message) {
        System.err.println("[rotate-credentials] FAIL: " + message);
        System.exit(1);
    }
}
