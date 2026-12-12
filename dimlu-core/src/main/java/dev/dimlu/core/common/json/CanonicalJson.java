package dev.dimlu.core.common.json;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 唯一 canonical JSON + sha256 + HMAC 实现（§1.4坑1、§6.4、AC-11）。
 * 规则：key 按 Unicode code point 升序、UTF-8、无空白、数字最短表示。
 * 全服务端只用这一份实现；前端 golden fixture 对拍同一规则。
 */
public final class CanonicalJson {

    /** 按 Unicode code point 比较（不是 UTF-16 code unit），避免代理对排序差异。 */
    private static final Comparator<String> CODE_POINT_ORDER = (a, b) -> {
        int ia = 0, ib = 0;
        while (ia < a.length() && ib < b.length()) {
            int ca = a.codePointAt(ia);
            int cb = b.codePointAt(ib);
            if (ca != cb) return Integer.compare(ca, cb);
            ia += Character.charCount(ca);
            ib += Character.charCount(cb);
        }
        return Integer.compare(a.length() - ia, b.length() - ib);
    };

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private CanonicalJson() {}

    /** 任意对象 -> canonical UTF-8 字节。 */
    public static byte[] canonicalBytes(Object value) {
        try {
            JsonNode node = value instanceof JsonNode jn ? jn : MAPPER.valueToTree(value);
            JsonNode sorted = sort(node);
            return MAPPER.writeValueAsBytes(sorted);
        } catch (Exception e) {
            throw new IllegalStateException("canonical json failed", e);
        }
    }

    public static String canonical(String json) {
        try {
            return new String(canonicalBytes(MAPPER.readTree(json)), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IllegalStateException("canonical json parse failed", e);
        }
    }

    /** 任意值 -> canonical JSON 字符串。 */
    public static String canonical(Object value) {
        return new String(canonicalBytes(value), StandardCharsets.UTF_8);
    }

    /** sha256(canonical(value)) -> 64 位小写 hex。 */
    public static String sha256(Object value) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return hex(md.digest(canonicalBytes(value)));
        } catch (Exception e) {
            throw new IllegalStateException("sha256 failed", e);
        }
    }

    /** sha256(canonical(json 字符串))，等价于 sha256(readTree(json))。 */
    public static String sha256Hex(String json) {
        try {
            return sha256(MAPPER.readTree(json));
        } catch (Exception e) {
            throw new IllegalStateException("sha256 parse failed", e);
        }
    }

    /** HMAC-SHA256(canonical(value), secret) -> hex。 */
    public static String hmacSha256(Object value, String secret) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return hex(mac.doFinal(canonicalBytes(value)));
        } catch (Exception e) {
            throw new IllegalStateException("hmac failed", e);
        }
    }

    private static JsonNode sort(JsonNode node) {
        if (node.isObject()) {
            ObjectNode out = MAPPER.createObjectNode();
            List<String> names = new ArrayList<>();
            Iterator<String> it = node.fieldNames();
            while (it.hasNext()) names.add(it.next());
            names.sort(CODE_POINT_ORDER);
            for (String name : names) out.set(name, sort(node.get(name)));
            return out;
        }
        if (node.isArray()) {
            ArrayNode out = MAPPER.createArrayNode();
            for (JsonNode child : node) out.add(sort(child));
            return out;
        }
        return node.deepCopy();
    }

    private static String hex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16));
            sb.append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }

    /** 常量时间比较，防签名侧信道。 */
    public static boolean constantEquals(String a, String b) {
        if (a == null || b == null) return false;
        byte[] aa = a.getBytes(StandardCharsets.UTF_8);
        byte[] bb = b.getBytes(StandardCharsets.UTF_8);
        if (aa.length != bb.length) return false;
        int diff = 0;
        for (int i = 0; i < aa.length; i++) diff |= aa[i] ^ bb[i];
        return diff == 0;
    }
}
