package dev.dimlu.core.flow.infra;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.JsonNode;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import com.networknt.schema.ValidationMessage;

import dev.dimlu.core.common.json.StructuralValidator.Issue;

/**
 * flow-model.v0.1.json 结构校验（P4-SPEC-ORCHESTRATION §3.1：唯一签发文件加载）。
 * 这是 draft-07 形状校验（structural 层）；语义规则（flow.* issue code）由 TS 权威编译期
 * 处理，Java 不复刻（§6.1 判据 1）——本类产生的 issue code 是 networknt 的 type/required 等
 * 通用形状码，不是平台语义码。
 */
@Component
public class FlowDeclarationSchemaValidator {

    private final JsonSchema schema;

    public FlowDeclarationSchemaValidator() {
        JsonSchemaFactory factory = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V7);
        try (InputStream in = getClass().getResourceAsStream("/schema/flow-model.v0.1.json")) {
            if (in == null) throw new IllegalStateException("schema/flow-model.v0.1.json not found on classpath");
            this.schema = factory.getSchema(in);
        } catch (Exception e) {
            throw new IllegalStateException("failed to load flow-model schema", e);
        }
    }

    /** 校验声明载荷（extensions["dimlu:flows"]）；空 flows 数组 = 形状合法。 */
    public List<Issue> validateDeclaration(JsonNode payload) {
        List<Issue> issues = new ArrayList<>();
        if (payload == null || !payload.isObject()) {
            issues.add(new Issue("", "type", "flow declaration must be an object"));
            return issues;
        }
        for (ValidationMessage vm : schema.validate(payload)) {
            String path = vm.getInstanceLocation() == null ? "" : vm.getInstanceLocation().toString();
            issues.add(new Issue(path, vm.getType(), vm.getMessage()));
        }
        return issues;
    }
}
