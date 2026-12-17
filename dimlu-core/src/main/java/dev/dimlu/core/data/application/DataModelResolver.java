package dev.dimlu.core.data.application;

import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import dev.dimlu.core.common.api.BusinessException;
import dev.dimlu.core.common.json.StructuralValidator.Issue;
import dev.dimlu.core.data.domain.DataConnection;
import dev.dimlu.core.data.port.ActiveReleaseDocumentPort;
import dev.dimlu.core.data.port.DataConnectionRepository;

/**
 * 声明解析器（P4-SPEC-DATA §2.1/§2.4/§4.1）：从当前 active release 的 bundle.document 中取
 * extensions['dimlu:dataModels'] / ['dimlu:connections'] 声明（含模型、连接、查询），
 * 只做形状校验（data-model.v0.1.json）与按 id 查找；不做 TS 语义规则复刻（§5.2）。
 */
@Component
public class DataModelResolver {

    public static final String MODELS_KEY = "dimlu:dataModels";
    public static final String CONNECTIONS_KEY = "dimlu:connections";

    private final ActiveReleaseDocumentPort documentPort;
    private final DataSchemaValidator validator;
    private final DataConnectionRepository connections;
    private final ObjectMapper mapper = new ObjectMapper();

    public DataModelResolver(ActiveReleaseDocumentPort documentPort, DataSchemaValidator validator,
                             DataConnectionRepository connections) {
        this.documentPort = documentPort;
        this.validator = validator;
        this.connections = connections;
    }

    /** 当前 active release 的模型声明（无 active release -> 422 dataModel.missing）。 */
    public JsonNode models(UUID appId) {
        JsonNode document = documentPort.currentDocument(appId);
        if (document == null) {
            throw issue("/transportId", "dataModel.missing", "no active release defines data models");
        }
        JsonNode payload = document.path("extensions").path(MODELS_KEY);
        if (payload.isMissingNode() || payload.isNull()) {
            throw issue("/" + MODELS_KEY, "dataModel.missing", "data models not declared in active release");
        }
        List<Issue> issues = validator.validateDeclaration(payload);
        if (!issues.isEmpty()) throw BusinessException.dataQueryInvalid(issues);
        return payload;
    }

    /** 已发布模型定义（草稿态模型不可写，AC-DA-03）。 */
    public JsonNode model(UUID appId, String modelId) {
        JsonNode models = models(appId).path("models");
        if (models.isArray()) {
            for (JsonNode m : models) {
                if (modelId.equals(m.path("id").asText())) return m;
            }
        }
        throw issue("/modelId", "dataModel.missing", "model not declared in active release: " + modelId);
    }

    /** 查询声明（transportId -> query spec）；缺失 422 connection.missing（查询未登记）。 */
    public JsonNode query(UUID appId, String transportId) {
        JsonNode document = documentPort.currentDocument(appId);
        if (document == null) {
            throw issue("/transportId", "connection.missing", "no active release declares data queries");
        }
        JsonNode payload = document.path("extensions").path(CONNECTIONS_KEY);
        JsonNode queries = payload.path("queries");
        if (queries.isMissingNode() || !queries.has(transportId)) {
            throw issue("/transportId", "connection.missing", "transport not declared in active release: " + transportId);
        }
        List<Issue> issues = validator.validateDeclaration(payload);
        if (!issues.isEmpty()) throw BusinessException.dataQueryInvalid(issues);
        return queries.get(transportId);
    }

    /**
     * 连接声明解析：优先 active release bundle 内的声明（不可变快照、无凭据值），
     * 未命中时回退 data_connections 表（运维预置连接，P4-SPEC-DATA §2.4 物理表）。
     * 凭据 env 引用名只用于运行期读取，绝不入日志/响应。
     */
    public DataConnection connection(UUID appId, String connectionId) {
        JsonNode document = documentPort.currentDocument(appId);
        if (document != null) {
            JsonNode declared = document.path("extensions").path(CONNECTIONS_KEY).path("connections");
            if (declared.isArray()) {
                for (JsonNode c : declared) {
                    if (connectionId.equals(c.path("id").asText())) {
                        return new DataConnection(null, appId, c.path("name").asText(),
                                c.path("kind").asText(), c.path("endpoint").asText(),
                                c.path("credentialEnv").asText(), null, null, null, null, null);
                    }
                }
            }
        }
        try {
            UUID id = UUID.fromString(connectionId);
            return connections.findByAppAndId(appId, id).orElseThrow(() ->
                    issue("/connectionId", "connection.missing", "connection not declared: " + connectionId));
        } catch (IllegalArgumentException badId) {
            throw issue("/connectionId", "connection.missing", "connection not declared: " + connectionId);
        }
    }

    /** 统一 issue 出口（P4-SPEC-DATA §4.4，data.issues 形状）。 */
    public static BusinessException issue(String path, String code, String message) {
        return BusinessException.dataQueryInvalid(List.of(new Issue(path, code, message)));
    }
}
