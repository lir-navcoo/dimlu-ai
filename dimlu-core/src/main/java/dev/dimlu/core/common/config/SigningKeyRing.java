package dev.dimlu.core.common.config;
// SECURITY-WAIVER E27: 本类只接收服务端 env 注入的密钥材料，不提供任何客户端入口；E28 校验熵下限。

import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import dev.dimlu.core.common.api.BusinessException;
import dev.dimlu.core.common.json.StructuralValidator.Issue;

/**
 * 签名密钥环（§6.4.6）：启动时校验配置，验签时按 kid 显式选钥。
 * 不遍历候选试签、不回显密钥值；未知 kid 统一映射 422 /key_id unknown_key。
 */
@Component
public class SigningKeyRing {

    /** 历史 bundle（无 key_id 字段）与存量 release 回填值。保留字，不得用于新签发。 */
    public static final String LEGACY_KID = "legacy-v1";

    private static final Pattern KID = Pattern.compile("^[a-z0-9][a-z0-9_-]{0,31}$");
    private static final int MIN_SECRET_BYTES = 32;
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final String activeKid;
    private final Map<String, String> secrets = new LinkedHashMap<>();

    public SigningKeyRing(DimluProperties props) {
        this.activeKid = requireKid(props.getSigningActiveKid(), "dimlu.signing-active-kid");
        if (LEGACY_KID.equals(activeKid)) {
            throw new IllegalStateException("dimlu.signing-active-kid 不得使用保留字 " + LEGACY_KID);
        }
        String activeSecret = requireSecret(props.getSigningSecret(), "dimlu.signing-secret");
        secrets.put(activeKid, activeSecret);
        parseAccepted(props.getSigningAcceptedKeys());
    }

    private void parseAccepted(String raw) {
        String json = raw == null || raw.isBlank() ? "{}" : raw;
        JsonNode root;
        try {
            root = MAPPER.readTree(json);
        } catch (Exception e) {
            throw new IllegalStateException("dimlu.signing-accepted-keys 必须是合法 JSON 对象字符串", e);
        }
        if (root == null || !root.isObject()) {
            throw new IllegalStateException("dimlu.signing-accepted-keys 必须是 JSON 对象字符串");
        }
        var fields = root.fields();
        while (fields.hasNext()) {
            var entry = fields.next();
            String kid = requireKid(entry.getKey(), "dimlu.signing-accepted-keys 的 kid");
            if (secrets.containsKey(kid)) {
                throw new IllegalStateException(
                        "dimlu.signing-accepted-keys 含重复 kid 或与 active kid 相同: " + kid);
            }
            if (!entry.getValue().isTextual()) {
                throw new IllegalStateException(
                        "dimlu.signing-accepted-keys 的 secret 必须是字符串: kid=" + kid);
            }
            String secret = requireSecret(entry.getValue().asText(),
                    "dimlu.signing-accepted-keys 中 kid=" + kid + " 的 secret");
            secrets.put(kid, secret);
        }
    }

    private static String requireKid(String kid, String field) {
        if (kid == null || !KID.matcher(kid).matches()) {
            throw new IllegalStateException(field + " 不符合 kid 格式 ^[a-z0-9][a-z0-9_-]{0,31}$");
        }
        return kid;
    }

    private static String requireSecret(String secret, String field) {
        if (secret == null || secret.getBytes(StandardCharsets.UTF_8).length < MIN_SECRET_BYTES) {
            throw new IllegalStateException(field + " 密钥材料不足 32 字节");
        }
        return secret;
    }

    /** 当前签发 kid。 */
    public String activeKid() {
        return activeKid;
    }

    /** 显式选钥；未知 kid 抛 422 unknown_key，不遍历候选、不回显候选列表。 */
    public String secretFor(String kid) {
        String secret = secrets.get(kid);
        if (secret == null) {
            throw BusinessException.validation(List.of(
                    new Issue("/key_id", "unknown_key", "signing key id is not accepted")));
        }
        return secret;
    }

    /** 启动覆盖检查（§6.4.3 / AC-30）：每个非删除 release 的 kid 都必须可验签。 */
    public void assertCoverage(Collection<String> releaseKids) {
        List<String> missing = releaseKids.stream()
                .filter(kid -> kid == null || !secrets.containsKey(kid))
                .distinct().sorted().toList();
        if (!missing.isEmpty()) {
            throw new IllegalStateException(
                    "signing key coverage check failed: release key_id not in active/accepted: " + missing
                            + "; check dimlu.signing-accepted-keys");
        }
    }
}
