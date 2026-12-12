package dev.dimlu.core.common;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import dev.dimlu.core.common.json.StructuralValidator;

/** 结构校验：合法 fixture 通过；破坏 schemaVersion 返回 issue（AC-04）。 */
class StructuralValidatorTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final StructuralValidator validator = new StructuralValidator();

    private JsonNode fixture(String name) throws Exception {
        try (InputStream in = getClass().getResourceAsStream("/fixtures/" + name)) {
            return mapper.readTree(in);
        }
    }

    @Test
    void validFixturePasses() throws Exception {
        assertTrue(validator.validate(fixture("page-one.json")).isEmpty());
        assertTrue(validator.validate(fixture("page-two.json")).isEmpty());
    }

    @Test
    void invalidSchemaVersionFails() throws Exception {
        JsonNode doc = fixture("page-one.json").deepCopy();
        ((com.fasterxml.jackson.databind.node.ObjectNode) doc).put("schemaVersion", "9.9.9");
        var issues = validator.validate(doc);
        assertEquals(1, issues.size());
        assertTrue(issues.stream().anyMatch(i -> i.path().contains("schemaVersion")));
    }
}
