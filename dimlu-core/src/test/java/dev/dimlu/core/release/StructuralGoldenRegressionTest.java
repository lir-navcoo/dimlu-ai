package dev.dimlu.core.release;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.InputStream;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import dev.dimlu.core.common.json.CanonicalJson;
import dev.dimlu.core.common.json.StructuralValidator;
import dev.dimlu.core.release.infra.StructuralCompileGate;
import dev.dimlu.core.release.port.CompileGatePort;

/**
 * AC-01 structural 模式逐字节回归（P3-SPEC §10 第 1 条 / §13 验证 1）：
 * P1 golden fixture（src/test/resources/fixtures/）全量跑 structural 门禁，
 * CompileResult 七字段与 P1 交付基线逐字节一致。期望值为 P1 基线字面量（b1ba824），不许改动；
 * 如本测试失败，说明 structural 行为漂移，必须修复实现而不是更新期望值。
 */
class StructuralGoldenRegressionTest {

    private static final String SHA256_EMPTY_DIAGNOSTICS = "4f53cda18c2baa0c0354bb5f9a3ecbe5ed12ab4d8e11ba873c2f11161202b945";
    // P1 交付基线（origin/main=b1ba824，2026-12-13 由 StructuralCompileGate 实测封存）
    private static final String GOLDEN_HASH_PAGE_ONE = "d1f255fb09ab92d9eddf7a0d12d05b64210a6668a65f22c8700fc3fc9dc7be09";
    private static final String GOLDEN_HASH_PAGE_TWO = "ef941ae597f315cd8a1ea2a7f781ae9acbdc883ad344362361881b24451ad2a6";
    private static final String GOLDEN_IR_PAGE_ONE = "{\"dependencies\":{\"actions\":{},\"components\":{}},"
            + "\"entryPageId\":\"pageOne\",\"id\":\"demoApp\",\"pages\":[{\"children\":[],\"id\":\"pageOne\","
            + "\"state\":[],\"title\":\"第一页\"}],\"schemaVersion\":\"0.1.0\",\"title\":\"演示应用\"}";
    private static final String GOLDEN_IR_PAGE_TWO = "{\"dependencies\":{\"actions\":{},\"components\":{}},"
            + "\"entryPageId\":\"pageTwo\",\"id\":\"demoApp\",\"pages\":[{\"children\":"
            + "[{\"component\":\"text\",\"id\":\"nodeOne\",\"props\":{\"text\":{\"kind\":\"literal\",\"value\":\"hello\"}}}],"
            + "\"id\":\"pageTwo\",\"state\":[],\"title\":\"第二页\"}],\"schemaVersion\":\"0.1.0\",\"title\":\"演示应用（第二版）\"}";

    private static JsonNode fixture(String name) throws Exception {
        try (InputStream in = StructuralGoldenRegressionTest.class.getResourceAsStream("/fixtures/" + name)) {
            return new ObjectMapper().readTree(in);
        }
    }

    private static void assertGolden(JsonNode document, String goldenHash, String goldenIr) {
        StructuralCompileGate gate = new StructuralCompileGate(new StructuralValidator());
        CompileGatePort.CompileResult r = gate.compile(document);
        assertEquals("application-schema@0.1", r.irFormat());
        assertEquals(goldenIr, r.irJson());
        assertEquals(goldenHash, r.schemaHash());
        assertEquals("structural-0.1.0", r.compilerVersion());
        assertEquals("[]", r.diagnosticsJson());
        assertEquals(SHA256_EMPTY_DIAGNOSTICS, r.diagnosticsDigest());
        assertEquals(List.of(), r.capabilities());
    }

    @Test
    void pageOneMatchesP1BaselineByteForByte() throws Exception {
        assertGolden(fixture("page-one.json"), GOLDEN_HASH_PAGE_ONE, GOLDEN_IR_PAGE_ONE);
    }

    @Test
    void pageTwoMatchesP1BaselineByteForByte() throws Exception {
        assertGolden(fixture("page-two.json"), GOLDEN_HASH_PAGE_TWO, GOLDEN_IR_PAGE_TWO);
    }

    @Test
    void failingDocumentStillProducesP1Style422() {
        // 反向：结构不过仍 422 + data.issues，形态与 P1 一致（空对象缺全部必填字段）
        StructuralCompileGate gate = new StructuralCompileGate(new StructuralValidator());
        try {
            gate.compile(new ObjectMapper().createObjectNode());
            throw new AssertionError("expected validation failure");
        } catch (dev.dimlu.core.common.api.BusinessException ex) {
            assertEquals("VALIDATION_FAILED", ex.error().name());
            assertEquals(422, ex.httpStatus());
        }
    }
}
