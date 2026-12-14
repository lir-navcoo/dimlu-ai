package dev.dimlu.core.data.application;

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
 * data-model.v0.1.json 结构校验（P4-SPEC-DATA §2.1，架构师回签唯一签发位置=dimlu-core 资源侧）。
 * 这是通用 draft-07 结构校验，只校验声明载荷形状；语义规则（issue code / 引用解析）仍由 TS
 * 权威编译期处理，Java 不复刻 validate.ts（§5.1/§5.2 权威边界）。
 */
@Component
public class DataSchemaValidator {

    private final JsonSchema schema;

    public DataSchemaValidator() {
        JsonSchemaFactory factory = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V7);
        try (InputStream in = getClass().getResourceAsStream("/schema/data-model.v0.1.json")) {
            if (in == null) throw new IllegalStateException("schema/data-model.v0.1.json not found on classpath");
            this.schema = factory.getSchema(in);
        } catch (Exception e) {
            throw new IllegalStateException("failed to load data-model schema", e);
        }
    }

    /** 校验声明载荷（extensions 的 dataModels/connections 集合）；空列表 = 形状合法。 */
    public List<Issue> validateDeclaration(JsonNode payload) {
        List<Issue> issues = new ArrayList<>();
        if (payload == null || !payload.isObject()) {
            issues.add(new Issue("", "type", "data declaration must be an object"));
            return issues;
        }
        for (ValidationMessage vm : schema.validate(payload)) {
            String path = vm.getInstanceLocation() == null ? "" : vm.getInstanceLocation().toString();
            issues.add(new Issue(path, vm.getType(), vm.getMessage()));
        }
        return issues;
    }
}
