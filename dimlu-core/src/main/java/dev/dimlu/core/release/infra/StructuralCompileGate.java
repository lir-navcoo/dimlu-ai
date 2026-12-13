package dev.dimlu.core.release.infra;

import java.util.List;
import java.util.Map;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.JsonNode;

import dev.dimlu.core.common.api.BusinessException;
import dev.dimlu.core.common.json.CanonicalJson;
import dev.dimlu.core.common.json.StructuralValidator;
import dev.dimlu.core.release.port.CompileGatePort;

/**
 * P1 结构门禁（§6.1 / AC-04）：只读导出的 draft-07 schema，无硬编码规则表，
 * 不重写 @dimlu/compiler。校验失败 422 + issues，不落库。
 * P3（契约 C4）：structural 为缺省兜底 Bean（matchIfMissing，存量升级零动作）；
 * compile.mode=node 时由 NodeCompileGate 接管 CompileGatePort。
 */
@Component
@ConditionalOnProperty(name = "dimlu.compile.mode", havingValue = "structural", matchIfMissing = true)
public class StructuralCompileGate implements CompileGatePort {

    private final StructuralValidator validator;

    public StructuralCompileGate(StructuralValidator validator) {
        this.validator = validator;
    }

    @Override
    public CompileResult compile(JsonNode document) {
        List<StructuralValidator.Issue> issues = validator.validate(document);
        if (!issues.isEmpty()) throw BusinessException.validation(issues);

        String canonical = CanonicalJson.canonical(document);
        String schemaHash = CanonicalJson.sha256Hex(canonical);
        String diagnosticsJson = "[]";
        String diagnosticsDigest = CanonicalJson.sha256Hex(diagnosticsJson);

        return new CompileResult(
                StructuralValidator.IR_FORMAT,
                canonical,
                schemaHash,
                StructuralValidator.COMPILER_VERSION,
                diagnosticsDigest,
                List.of(),
                diagnosticsJson);
    }

    /** 供 revision 创建复用同一份结构校验（AC-06 gate_result）。 */
    public void assertStructuralPass(JsonNode document) {
        List<StructuralValidator.Issue> issues = validator.validate(document);
        if (!issues.isEmpty()) throw BusinessException.validation(issues);
    }
}
