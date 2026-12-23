package dev.dimlu.core.flow.engine;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;

import dev.dimlu.core.common.api.BusinessException;
import dev.dimlu.core.common.api.PageResult;
import dev.dimlu.core.flow.port.FlowEnginePort;

/**
 * 执行历史投影（P4-SPEC-ORCHESTRATION §5.5/§7.2 #29/#30）：唯一历史源 = Flowable 原生
 * ACT_HI_*（无双源漂移）；全部查询经 FlowEnginePort（隔离单点，tenantId 强制）。
 * triggerType 推导（§7.2）：businessKey "row:" 前缀 = data.changed；其余读启动变量（≤100 行分页，
 * 变量读取量有界）。
 */
@Service
public class FlowRunQueryService {

    private final FlowEnginePort engine;

    public FlowRunQueryService(FlowEnginePort engine) {
        this.engine = engine;
    }

    public record FlowRunProjection(String processInstanceId, String flowId, String triggerType,
                                    String businessKey, Instant startTime, Instant endTime,
                                    Long durationMs, String state) {}

    public PageResult<FlowRunProjection> list(UUID tenantId, UUID appId, String flowId, String status,
                                              long page, long limit) {
        String normalizedStatus = normalizeStatus(status);
        List<FlowRunProjection> items = engine
                .listRuns(tenantId, appId, flowId, normalizedStatus, limit, (page - 1) * limit)
                .stream().map(run -> project(tenantId, run)).toList();
        long total = engine.countRuns(tenantId, appId, flowId, normalizedStatus);
        return PageResult.of(items, total, page, Math.toIntExact(limit));
    }

    /** #30 详情：历史 + 步骤明细（ACT_HI_ACTINST）+ lastError/initiator 变量。 */
    public Map<String, Object> detail(UUID tenantId, UUID appId, String processInstanceId) {
        FlowEnginePort.RunListItem run = engine.findRun(tenantId, appId, processInstanceId)
                .orElseThrow(BusinessException::notFound);
        Map<String, String> vars = variableMap(tenantId, processInstanceId);
        List<Map<String, Object>> steps = engine.activityInstances(tenantId, processInstanceId)
                .stream().map(a -> {
                    Map<String, Object> step = new java.util.LinkedHashMap<String, Object>();
                    step.put("activityId", a.getActivityId());
                    step.put("name", a.getActivityName());
                    step.put("type", a.getActivityType());
                    step.put("startTime", toIso(a.getStartTime()));
                    step.put("endTime", toIso(a.getEndTime()));
                    step.put("status", a.getEndTime() == null ? "running" : "completed");
                    return step;
                }).toList();
        Map<String, Object> detail = new java.util.LinkedHashMap<>();
        detail.put("processInstanceId", run.processInstanceId());
        detail.put("flowId", run.flowId());
        detail.put("triggerType", triggerTypeOf(run.businessKey(), vars));
        detail.put("businessKey", run.businessKey());
        detail.put("state", stateOf(run.endTime(), run.deleteReason()));
        detail.put("startTime", toIso(run.startTime()));
        detail.put("endTime", toIso(run.endTime()));
        detail.put("steps", steps);
        detail.put("lastError", vars.getOrDefault("lastError", null));
        detail.put("initiator", vars.getOrDefault("initiator", null));
        return detail;
    }

    private FlowRunProjection project(UUID tenantId, FlowEnginePort.RunListItem run) {
        Map<String, String> vars = "row".equals(prefixOf(run.businessKey()))
                ? Map.of() : variableMap(tenantId, run.processInstanceId());
        return new FlowRunProjection(run.processInstanceId(), run.flowId(),
                triggerTypeOf(run.businessKey(), vars), run.businessKey(),
                toInstant(run.startTime()), toInstant(run.endTime()),
                run.endTime() == null ? null : run.endTime().getTime() - run.startTime().getTime(),
                stateOf(run.endTime(), run.deleteReason()));
    }

    private Map<String, String> variableMap(UUID tenantId, String processInstanceId) {
        Map<String, String> vars = new java.util.HashMap<>();
        for (var v : engine.variablesOf(tenantId, processInstanceId)) {
            vars.put(v.getVariableName(), v.getValue() == null ? null : String.valueOf(v.getValue()));
        }
        return vars;
    }

    private static String prefixOf(String businessKey) {
        return businessKey == null || !businessKey.contains(":")
                ? "" : businessKey.split(":", 2)[0];
    }

    private static String triggerTypeOf(String businessKey, Map<String, String> vars) {
        if ("row".equals(prefixOf(businessKey))) return "data.changed";
        String type = vars.get("triggerType");
        return type == null ? "scheduled" : type;
    }

    private static String stateOf(java.util.Date endTime, String deleteReason) {
        if (endTime == null) return "running";
        return deleteReason == null || deleteReason.isBlank() ? "completed" : "failed";
    }

    private static String normalizeStatus(String status) {
        if (status == null || status.isBlank()) return null;
        if (List.of("running", "completed", "failed").contains(status)) return status;
        throw BusinessException.badRequest(List.of(java.util.Map.of(
                "path", "/status", "code", "invalid",
                "message", "status must be running|completed|failed")));
    }

    private static Instant toInstant(java.util.Date date) {
        return date == null ? null : date.toInstant();
    }

    private static String toIso(java.util.Date date) {
        return date == null ? null : date.toInstant().toString();
    }
}
