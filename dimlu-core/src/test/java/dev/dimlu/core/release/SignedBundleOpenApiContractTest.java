package dev.dimlu.core.release;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import dev.dimlu.core.common.config.DimluProperties;
import dev.dimlu.core.common.config.SigningKeyRing;
import dev.dimlu.core.release.application.BundleBuilder;
import dev.dimlu.core.release.domain.CompiledBundle;
import dev.dimlu.core.release.port.CompileGatePort;

/**
 * C7 契约真实性：OpenAPI SignedBundle schema 与 BundleBuilder.toJson 真实序列化字段双向对齐。
 * 防止「空 schema / 字段漂移」（GLOBAL-REVIEW P2 架构项）导致的假契约。
 */
class SignedBundleOpenApiContractTest {

    private static final Path OPENAPI = Path.of("..", "docs", "api", "openapi.yaml");
    private static final String HASH = "a".repeat(64);
    private static final Pattern PROPERTY = Pattern.compile("^        ([A-Za-z0-9_]+):");
    private static final Pattern REQUIRED = Pattern.compile("^        - ([A-Za-z0-9_]+)\\s*$");

    private final ObjectMapper mapper = new ObjectMapper();

    private static BundleBuilder bundles() {
        DimluProperties p = new DimluProperties();
        p.setSigningActiveKid("k1");
        p.setSigningSecret("s".repeat(40));
        p.setSigningAcceptedKeys("{}");
        return new BundleBuilder(new SigningKeyRing(p));
    }

    private static CompileGatePort.CompileResult compiled(Map<String, String> flowHashes) {
        return new CompileGatePort.CompileResult("application-schema@0.1",
                "{\"screen\":{\"id\":\"root\"}}", HASH, "structural-1.0", "diag-digest",
                List.of(), "[]", flowHashes);
    }

    private static String signedBundleBlock() throws Exception {
        assertTrue(Files.isRegularFile(OPENAPI), "找不到 openapi.yaml: " + OPENAPI.toAbsolutePath());
        List<String> lines = Files.readAllLines(OPENAPI);
        int start = -1;
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).equals("    SignedBundle:")) {
                start = i;
                break;
            }
        }
        assertTrue(start >= 0, "openapi.yaml 缺少 SignedBundle schema");
        StringBuilder block = new StringBuilder();
        for (int i = start + 1; i < lines.size(); i++) {
            String line = lines.get(i);
            if (line.matches("^    [A-Za-z0-9_]+:.*")) break;
            block.append(line).append('\n');
        }
        return block.toString();
    }

    private static Set<String> topLevelFields(String block, String section) {
        Set<String> out = new LinkedHashSet<>();
        boolean in = false;
        for (String line : block.split("\n")) {
            if (line.equals("      " + section + ":")) {
                in = true;
                continue;
            }
            if (in) {
                if (line.matches("^      [A-Za-z0-9_]+:.*")) break;
                Matcher m = (section.equals("required") ? REQUIRED : PROPERTY).matcher(line);
                if (m.find()) out.add(m.group(1));
            }
        }
        return out;
    }

    @Test
    void serializedFieldsMatchOpenApiPropertiesAndRequired() throws Exception {
        String block = signedBundleBlock();
        Set<String> declared = topLevelFields(block, "properties");
        Set<String> required = topLevelFields(block, "required");
        assertTrue(declared.size() >= 10, "SignedBundle 不应是空 schema：" + declared);

        JsonNode ir = mapper.readTree("{\"screen\":{\"id\":\"root\"}}");
        BundleBuilder builder = bundles();
        CompiledBundle bundle = builder.build(compiled(Map.of()), ir);
        JsonNode json = mapper.readTree(builder.toJson(bundle));

        Set<String> actual = new LinkedHashSet<>();
        json.fieldNames().forEachRemaining(actual::add);
        Set<String> expectedWithoutFlows = new LinkedHashSet<>(declared);
        expectedWithoutFlows.remove("flowHashes");
        assertEquals(expectedWithoutFlows, actual, "序列化字段与 OpenAPI properties 不一致（无流程声明场景）");
        for (String field : required) {
            assertTrue(actual.contains(field), "OpenAPI required 字段缺失：" + field);
        }
        assertTrue(!actual.contains("flowHashes"), "无流程声明时 flowHashes 必须省略（存量逐字节兼容）");
    }

    @Test
    void flowHashesFieldMatchesOpenApiAndParticipatesInBundleKey() throws Exception {
        Set<String> declared = topLevelFields(signedBundleBlock(), "properties");
        assertTrue(declared.contains("flowHashes"), "OpenAPI 缺少 C3 flowHashes 字段");

        JsonNode ir = mapper.readTree("{\"screen\":{\"id\":\"root\"}}");
        BundleBuilder builder = bundles();
        CompiledBundle without = builder.build(compiled(Map.of()), ir);
        CompiledBundle with = builder.build(compiled(Map.of("f1", HASH)), ir);

        JsonNode json = mapper.readTree(builder.toJson(with));
        Set<String> actual = new LinkedHashSet<>();
        json.fieldNames().forEachRemaining(actual::add);
        assertEquals(declared, actual, "含流程声明场景序列化字段与 OpenAPI properties 不一致");
        assertEquals(HASH, json.path("flowHashes").path("f1").asText());
        assertTrue(json.path("flowHashes").path("f1").asText().matches("^[0-9a-f]{64}$"),
                "flowHashes 值须为 64 位小写 sha256（匹配 OpenAPI pattern）");
        assertTrue(!builder.bundleKey(without).equals(builder.bundleKey(with)),
                "flowHashes 是内容字段，必须参与 bundle_key 与签名");
        builder.verify(with, HASH, "k1");
    }
}
