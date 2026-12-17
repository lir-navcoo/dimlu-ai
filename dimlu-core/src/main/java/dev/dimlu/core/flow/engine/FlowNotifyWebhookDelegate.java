package dev.dimlu.core.flow.engine;

import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.flowable.common.engine.api.delegate.Expression;
import org.flowable.engine.delegate.DelegateExecution;
import org.flowable.engine.delegate.JavaDelegate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Scope;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

import dev.dimlu.core.common.api.BusinessException;
import dev.dimlu.core.common.vault.CredentialDecryptException;
import dev.dimlu.core.common.vault.CredentialMissingException;
import dev.dimlu.core.data.application.ConnectionCredentialResolver;
import dev.dimlu.core.data.application.DataModelResolver;
import dev.dimlu.core.data.application.HttpOutboundClient;
import dev.dimlu.core.data.application.HttpQueryExecutor;
import dev.dimlu.core.data.domain.DataConnection;
import dev.dimlu.core.flow.config.FlowEngineConstants;

/**
 * 白名单 delegate 第 6 bean：notifyWebhook 通知步骤（P4-SPEC-INTEGRATION §4，AC-INT-07/08/09）。
 * <ul>
 * <li>投递语义 at-most-once（§4.1）：无重试、无 outbox、无去重——失败 = run 失败指名，
 * 明细进 ACT_HI 步骤 + lastError 流程变量；外部系统按 body 内业务键幂等去重。</li>
 * <li>请求形态固定（§4.2）：POST + Content-Type application/json + 凭据认证头
 * （Bearer 前缀走 Authorization、否则 X-Api-Key）；method/headers 不可配置。</li>
 * <li>安全域（§4.3）：allowlist 强制（空=全拒）、Redirect.NEVER、3s 超时、body ≤16KB
 * 运行期兜底、响应 ≤64KB 丢弃不存（只记 httpStatus 到步骤摘要）。</li>
 * <li>凭据双轨（§15.3）：env 引用读 env / 加密列服务端解密；缺失/解密失败 run 失败
 * 指名分类（credential_missing/credential_decrypt），不含凭据值（E16）。</li>
 * </ul>
 */
@Component("flowNotifyWebhookDelegate")
@Scope("prototype")
public class FlowNotifyWebhookDelegate implements JavaDelegate {

    private Expression stepJson;

    private final DataModelResolver resolver;
    private final ConnectionCredentialResolver credentials;
    private final HttpOutboundClient outbound;

    @Autowired
    public FlowNotifyWebhookDelegate(DataModelResolver resolver, ConnectionCredentialResolver credentials,
                                     HttpOutboundClient outbound) {
        this.resolver = resolver;
        this.credentials = credentials;
        this.outbound = outbound;
    }

    @Override
    public void execute(DelegateExecution execution) {
        FlowStepSupport.withinFlowContext(execution, () -> {
            JsonNode step = FlowStepSupport.readStepJson(stepJson).path("step");
            String stepId = step.path("id").asText();
            try {
                executeStep(execution, step, stepId);
            } catch (FlowStepSupport.FlowStepException e) {
                execution.setVariable(FlowStepSupport.VAR_LAST_ERROR, e.getMessage());
                throw e;
            } catch (BusinessException e) {
                // 连接解析 422（connection.missing 等）归一为 run 失败指名：issue code + 声明的连接引用，
                // 不透传 HTTP 层 message（防底层细节带出 URL/凭据，E16）
                throw FlowStepSupport.fail(execution, "step " + stepId + " notifyWebhook rejected: "
                        + issueCodes(e) + " (connection " + step.path("connectionId").asText() + ")");
            } catch (Exception e) {
                // 兜底：只记类型，不记 e.getMessage()（防底层异常携带 URL/凭据片段，E16）
                throw FlowStepSupport.fail(execution,
                        "step " + stepId + " notifyWebhook failed: " + e.getClass().getSimpleName());
            }
            return null;
        });
    }

    private void executeStep(DelegateExecution execution, JsonNode step, String stepId) {
        UUID appId = UUID.fromString(String.valueOf(execution.getVariable(FlowStepSupport.VAR_APP_ID)));
        String connectionId = step.path("connectionId").asText();
        if (connectionId == null || connectionId.isBlank()) {
            throw FlowStepSupport.fail(execution,
                    "step " + stepId + " notifyWebhook rejected: connectionId required");
        }
        DataConnection connection = resolver.connection(appId, connectionId);
        if (!"http".equals(connection.kind())) {
            throw FlowStepSupport.fail(execution, "step " + stepId
                    + " notifyWebhook rejected: connection requires kind http: " + connectionId);
        }
        String credential = resolveCredential(execution, appId, connection, connectionId, stepId);
        String path = HttpQueryExecutor.bindPath(step.path("pathTemplate").asText("/"),
                resolveParams(execution, step.path("params")));
        byte[] body = resolveBody(execution, step.path("body"), stepId);
        if (body.length > FlowEngineConstants.WEBHOOK_BODY_MAX_BYTES) {
            throw FlowStepSupport.fail(execution,
                    "step " + stepId + " notifyWebhook rejected: body exceeds "
                            + FlowEngineConstants.WEBHOOK_BODY_MAX_BYTES + " bytes");
        }
        HttpOutboundClient.Outcome outcome = outbound.postJson(connection.endpoint(), path,
                credential == null ? "" : credential, body);
        if (!outcome.ok()) {
            // allowlist 外/超时/不可达：run 失败指名分类（§4.4，不静默跳过）
            throw FlowStepSupport.fail(execution, "step " + stepId + " notifyWebhook failed: "
                    + switch (outcome.reason()) {
                        case ALLOWLIST_DENIED -> "allowlist_denied";
                        case TIMEOUT -> "timeout";
                        case UNREACHABLE -> "unreachable";
                    });
        }
        if (outcome.httpStatus() == null || outcome.httpStatus() < 200 || outcome.httpStatus() >= 300) {
            // 非 2xx = 失败（不把 4xx 当成功，§4.4）；只记状态码不含响应体
            throw FlowStepSupport.fail(execution, "step " + stepId + " notifyWebhook failed: httpStatus="
                    + outcome.httpStatus());
        }
        // 成功：响应体丢弃，摘要 {httpStatus} 入流程变量（§4.2/E16）
        ObjectNode summary = JsonNodeFactory.instance.objectNode();
        summary.put("httpStatus", outcome.httpStatus());
        FlowStepSupport.setStepResult(execution, stepId, summary);
    }

    /** BusinessException data.issues 的 code 集合（如 connection.missing）；data 形状兼容 List/Map，无 issues 回退错误码名。 */
    private static String issueCodes(BusinessException e) {
        try {
            Object data = e.data();
            List<?> issues = null;
            if (data instanceof List<?> list) {
                issues = list;
            } else if (data instanceof Map<?, ?> map && map.get("issues") instanceof List<?> wrapped) {
                issues = wrapped;
            }
            if (issues != null) {
                String codes = issues.stream()
                        .filter(i -> i instanceof dev.dimlu.core.common.json.StructuralValidator.Issue)
                        .map(i -> ((dev.dimlu.core.common.json.StructuralValidator.Issue) i).code())
                        .distinct()
                        .collect(java.util.stream.Collectors.joining(","));
                if (!codes.isEmpty()) return codes;
            }
        } catch (RuntimeException ignored) {
            // 归一化失败回退错误码名，不影响 run 失败语义
        }
        return e.error().name();
    }

    /**
     * 凭据双轨解析（§15.3）：env 模式缺失 = credential_missing；加密模式解密失败 = credential_decrypt。
     * lastError 只含分类与连接引用，不含凭据值（§4.4/E16）。
     */
    private String resolveCredential(DelegateExecution execution, UUID appId, DataConnection connection,
                                     String connectionRef, String stepId) {
        try {
            return credentials.resolve(appId, connection, connectionRef);
        } catch (CredentialMissingException e) {
            throw FlowStepSupport.fail(execution, "step " + stepId
                    + " notifyWebhook failed: credential_missing (connection " + connectionRef + ")");
        } catch (CredentialDecryptException e) {
            throw FlowStepSupport.fail(execution, "step " + stepId
                    + " notifyWebhook failed: credential_decrypt (connection " + connectionRef + ")");
        }
    }

    /** params：{name: 字面量|$path} → 全字面量对象（bindPath 做 :param URL 编码替换）。 */
    private JsonNode resolveParams(DelegateExecution execution, JsonNode params) {
        if (params == null || params.isMissingNode() || params.isNull()) {
            return JsonNodeFactory.instance.objectNode();
        }
        if (!params.isObject()) {
            throw new FlowStepSupport.FlowStepException("notifyWebhook params must be an object");
        }
        ObjectNode resolved = JsonNodeFactory.instance.objectNode();
        params.fields().forEachRemaining(e -> resolved.set(e.getKey(),
                FlowStepSupport.resolveOperand(execution, e.getValue())));
        return resolved;
    }

    /** body：JSON object，叶子 = 字面量|$path（递归对象/数组）；返回序列化字节（≤16KB 校验在调用方）。 */
    private byte[] resolveBody(DelegateExecution execution, JsonNode body, String stepId) {
        if (body == null || body.isMissingNode() || body.isNull() || !body.isObject()) {
            throw new FlowStepSupport.FlowStepException("step " + stepId + ": body must be an object");
        }
        JsonNode resolved = resolveLeaves(execution, body);
        return resolved.toString().getBytes(StandardCharsets.UTF_8);
    }

    private JsonNode resolveLeaves(DelegateExecution execution, JsonNode node) {
        // $path 引用（{"$path": "..."} 单键对象）先于对象递归判定——引用本身不是普通对象字面量
        if (node.isObject() && node.has("$path") && node.size() == 1) {
            return FlowStepSupport.resolveOperand(execution, node);
        }
        if (node.isObject()) {
            ObjectNode out = JsonNodeFactory.instance.objectNode();
            Iterator<Map.Entry<String, JsonNode>> fields = node.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> f = fields.next();
                out.set(f.getKey(), resolveLeaves(execution, f.getValue()));
            }
            return out;
        }
        if (node.isArray()) {
            com.fasterxml.jackson.databind.node.ArrayNode out = JsonNodeFactory.instance.arrayNode();
            for (JsonNode item : node) {
                out.add(resolveLeaves(execution, item));
            }
            return out;
        }
        return node;
    }
}
