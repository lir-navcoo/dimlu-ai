package dev.dimlu.core.common;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import dev.dimlu.core.common.json.CanonicalJson;

/** canonical JSON：key 升序、顺序无关、sha256 稳定、HMAC 可验（AC-11）。 */
class CanonicalJsonTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void keyOrderDoesNotAffectCanonicalOrHash() throws Exception {
        JsonNode a = mapper.readTree("{\"b\":1,\"a\":2}");
        JsonNode b = mapper.readTree("{\"a\":2,\"b\":1}");
        assertEquals(CanonicalJson.canonical(a), CanonicalJson.canonical(b));
        assertEquals("{\"a\":2,\"b\":1}", CanonicalJson.canonical(a));
        assertEquals(CanonicalJson.sha256(a), CanonicalJson.sha256(b));
    }

    @Test
    void nestedAndArrayCanonicalStable() throws Exception {
        JsonNode doc = mapper.readTree("{\"z\":[{\"y\":1,\"x\":2}],\"a\":\"中文\"}");
        String canonical = CanonicalJson.canonical(doc);
        assertEquals("{\"a\":\"中文\",\"z\":[{\"x\":2,\"y\":1}]}", canonical);
    }

    @Test
    void sha256Is64LowerCaseHex() {
        String hash = CanonicalJson.sha256(Map.of("revisionId", "abc"));
        assertEquals(64, hash.length());
        assertTrue(hash.matches("[0-9a-f]{64}"));
    }

    @Test
    void hmacMatchesAndRejectsTamper() {
        String secret = "test-signing-secret-1234567890";
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ir", "value");
        String sig = CanonicalJson.hmacSha256(body, secret);
        assertTrue(CanonicalJson.constantEquals(sig, CanonicalJson.hmacSha256(body, secret)));
        assertFalse(CanonicalJson.constantEquals(sig, "deadbeef"));
        assertNotEquals(sig, CanonicalJson.hmacSha256(body, "other-secret"));
    }
}
