package dev.dimlu.core.common.json;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.JsonNode;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import com.networknt.schema.ValidationMessage;

/**
 * draft-07 结构校验（§6.1）：复用 public/schema/application.v0.1.json 的同一份导出文件，
 * 不重写 @dimlu/compiler 规则。校验失败返回带 JSON Pointer 的 issues。
 */
@Component
public class StructuralValidator {

    /** 与 schemaVersion const 对齐；P1 固定。 */
    public static final String SCHEMA_VERSION = "0.1.0";
    public static final String COMPILER_VERSION = "structural-0.1.0";
    public static final String IR_FORMAT = "application-schema@0.1";

    private final JsonSchema schema;

    public StructuralValidator() {
        JsonSchemaFactory factory = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V7);
        try (InputStream in = getClass().getResourceAsStream("/schema/application.v0.1.json")) {
            if (in == null) throw new IllegalStateException("schema/application.v0.1.json not found on classpath");
            this.schema = factory.getSchema(in);
        } catch (Exception e) {
            throw new IllegalStateException("failed to load application schema", e);
        }
    }

    /** 校验 document；返回空列表表示通过。 */
    public List<Issue> validate(JsonNode document) {
        List<Issue> issues = new ArrayList<>();
        if (document == null || !document.isObject()) {
            issues.add(new Issue("", "type", "document must be an object"));
            return issues;
        }
        for (ValidationMessage vm : schema.validate(document)) {
            String path = vm.getInstanceLocation() == null ? "" : vm.getInstanceLocation().toString();
            issues.add(new Issue(path, vm.getType(), vm.getMessage()));
        }
        return issues;
    }

    public record Issue(String path, String code, String message) {}
}
