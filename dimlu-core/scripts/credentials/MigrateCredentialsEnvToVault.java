// C5 凭据迁移 runbook（P4-SPEC-INTEGRATION §15.3）：env 引用 → 加密列（可选、运维手工触发、幂等）。
// 遍历 env 模式行：读 env 值 -> AES-256-GCM 加密落 credential_cipher -> 置空 credential_env；
// 单行单事务、失败即停指名连接 id；脚本不打印任何明文（E16）。
// Java 单文件源码直跑（PG 驱动复用 dimlu-core.jar classpath，零新依赖）。
//
// 前置：DIMLU_PG_URL、DIMLU_PG_USER/DIMLU_PG_PASSWORD（如库需认证）、
//       DIMLU_C2_CREDENTIALS_MASTER_KEY（32 字节 base64/hex）、
//       目标行 env 引用指向的变量必须在脚本进程 env 可用。
//
// 用法：java -cp <dimlu-core.jar> scripts/credentials/MigrateCredentialsEnvToVault.java [--dry-run]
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

public class MigrateCredentialsEnvToVault {

    private static final Pattern ENV_PATTERN = Pattern.compile("^DIMLU_C2_[A-Z0-9_]+$");
    private static final Pattern HEX_64 = Pattern.compile("^[0-9a-fA-F]{64}$");
    private static final Pattern B64_44 = Pattern.compile("^[A-Za-z0-9+/]{43}=$");
    private static final SecureRandom RANDOM = new SecureRandom();
    private static boolean dryRun = false;
    private static int migrated = 0;

    public static void main(String[] args) throws Exception {
        for (String a : args) if ("--dry-run".equals(a)) dryRun = true;
        SecretKey key = parseKey(requireEnv("DIMLU_C2_CREDENTIALS_MASTER_KEY"));
        Connection conn = openConnection();
        List<String[]> rows = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT tenant_id, app_id, id, credential_env FROM data_connections "
                        + "WHERE deleted_at IS NULL AND credential_env IS NOT NULL "
                        + "AND credential_cipher IS NULL ORDER BY created_at, id");
                ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                rows.add(new String[]{rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4)});
            }
        }
        System.out.println("[migrate-credentials] keyFp=" + fingerprint(key)
                + " 待迁移行数: " + rows.size() + (dryRun ? "（dry-run，不写库）" : ""));
        conn.setAutoCommit(false);
        for (String[] row : rows) {
            String tenantId = row[0], appId = row[1], id = row[2], envName = row[3];
            if (envName == null || !ENV_PATTERN.matcher(envName).matches()) {
                conn.rollback();
                fail("连接 " + id + " credential_env 引用名不合法（^DIMLU_C2_[A-Z0-9_]+$）: " + envName);
            }
            String value = System.getenv(envName);
            if (value == null || value.isBlank()) {
                conn.rollback();
                fail("env 未设置，迁移中止（连接 " + id + "，env 引用 " + envName + "）；"
                        + "该连接凭据需手工重录后再跑");
            }
            if (dryRun) {
                System.out.println("[migrate-credentials] dry-run 将迁移: connection=" + id + " env=" + envName);
                continue;
            }
            String cipherText = encrypt(key, value.trim(), aad(tenantId, appId, id));
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE data_connections SET credential_cipher = ?, credential_env = NULL, updated_at = ? "
                            + "WHERE id = CAST(? AS uuid) AND credential_env IS NOT NULL AND credential_cipher IS NULL")) {
                ps.setString(1, cipherText);
                ps.setTimestamp(2, new Timestamp(System.currentTimeMillis()));
                ps.setString(3, id);
                ps.executeUpdate();
            }
            conn.commit(); // 单行单事务：失败即停指名 id（§15.3）
            migrated++;
            System.out.println("[migrate-credentials] 已迁移: connection=" + id);
        }
        conn.setAutoCommit(true);
        conn.close();
        System.out.println("[migrate-credentials] 完成: 迁移 " + migrated + " 行（明文未打印、未落盘）。"
                + "存量部署可继续双轨共存（§15.3）；回滚（仅本地/测试）= 置回 credential_env 并清空 credential_cipher。");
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

    static String aad(String tenantId, String appId, String connectionId) {
        return tenantId + "|" + appId + "|" + connectionId;
    }

    static SecretKey parseKey(String raw) {
        String t = raw == null ? "" : raw.trim();
        byte[] key = null;
        if (HEX_64.matcher(t).matches()) {
            key = new byte[32];
            for (int i = 0; i < 32; i++) key[i] = (byte) Integer.parseInt(t.substring(i * 2, i * 2 + 2), 16);
        } else if (B64_44.matcher(t).matches()) {
            byte[] decoded = Base64.getDecoder().decode(t);
            if (decoded.length == 32) key = decoded;
        }
        if (key == null) fail("DIMLU_C2_CREDENTIALS_MASTER_KEY 格式非法：期望 32 字节"
                + "（base64 44 字符或 hex 64 字符）");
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
        if (v == null || v.isBlank()) fail(name + " 未设置（迁移前置；主密钥治理见 docs/runbooks/credential-vault-runbook.md）");
        return v;
    }

    static void fail(String message) {
        System.err.println("[migrate-credentials] FAIL: " + message);
        System.exit(1);
    }
}
