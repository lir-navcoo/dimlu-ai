package dev.dimlu.core.flow;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import dev.dimlu.core.flow.domain.FlowDeploymentRecord;
import dev.dimlu.core.flow.domain.FlowWebhook;
import dev.dimlu.core.flow.port.ActiveReleaseFlowBundle;
import dev.dimlu.core.flow.port.FlowDeploymentLedger;
import dev.dimlu.core.flow.port.FlowEnginePort;
import dev.dimlu.core.flow.port.FlowWebhookRepository;

/** C3 测试共享 fakes：引擎端口/台账/声明 bundle/webhook 仓 + ObjectProvider 缝位工具。 */
public final class FlowFakes {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private FlowFakes() {}

    /** 最小 ObjectProvider 实现（测试注入单值；仅覆盖 deployer/单点实际调用的方法）。 */
    public static <T> org.springframework.beans.factory.ObjectProvider<T> providerOf(T value) {
        return new org.springframework.beans.factory.ObjectProvider<>() {
            @Override public T getObject() { return value; }
            @Override public T getObject(Object... args) { return value; }
            @Override public T getIfAvailable() { return value; }
            @Override public T getIfUnique() { return value; }
        };
    }

    public static JsonNode document(String documentJson) {
        try {
            return MAPPER.readTree(documentJson);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** 引擎端口 fake：记录全部调用并回放可控行为（隔离单点契约测试用）。 */
    public static class FakeEngine implements FlowEnginePort {
        public record DeployCall(UUID tenantId, String flowId, String name, String bpmnXml) {}
        public final List<DeployCall> deploys = new ArrayList<>();
        public final List<String> cancelledTimerDefinitions = new ArrayList<>();
        public final Map<String, String> startedInstances = new HashMap<>();
        public final List<Map<String, Object>> startedVariables = new ArrayList<>();
        public long unfinishedCount = 0;
        public String nextInstanceId = "run-1";
        /** A-2 收敛：预置的 deadletter 作业 + 已收敛的实例集合。 */
        public final List<DeadletterInfo> deadletters = new ArrayList<>();
        public final java.util.Set<String> convergedInstances = new java.util.LinkedHashSet<>();
        /** P2-1 回归：记录每次 variablesOf 调用的 tenantId（单点强制参数传递）。 */
        public final List<UUID> variablesOfTenants = new ArrayList<>();

        @Override
        public DeploymentInfo deploy(UUID tenantId, String flowId, String deploymentName, String bpmnXml) {
            deploys.add(new DeployCall(tenantId, flowId, deploymentName, bpmnXml));
            return new DeploymentInfo("dep-" + deploys.size(), "def-" + flowId + ":1", flowId);
        }

        @Override
        public String start(UUID tenantId, String flowKey, String businessKey, Map<String, Object> variables) {
            String id = nextInstanceId + "-" + (startedInstances.size() + 1);
            startedInstances.put(id, flowKey + "|" + businessKey);
            startedVariables.add(new HashMap<>(variables));
            return id;
        }

        @Override
        public long unfinishedCount(UUID tenantId, UUID appId) { return unfinishedCount; }

        @Override
        public List<RunListItem> listRuns(UUID tenantId, UUID appId, String flowId, String status,
                                          long limit, long offset) {
            return List.of();
        }

        @Override
        public long countRuns(UUID tenantId, UUID appId, String flowId, String status) { return 0; }

        @Override
        public Optional<RunListItem> findRun(UUID tenantId, UUID appId, String processInstanceId) {
            return Optional.empty();
        }

        @Override
        public List<org.flowable.engine.history.HistoricActivityInstance> activityInstances(
                UUID tenantId, String processInstanceId) { return List.of(); }

        @Override
        public List<org.flowable.variable.api.history.HistoricVariableInstance> variablesOf(
                UUID tenantId, String processInstanceId) {
            variablesOfTenants.add(tenantId);
            return List.of();
        }

        @Override
        public List<DeadletterInfo> listDeadletters() { return new ArrayList<>(deadletters); }

        @Override
        public boolean convergeDeadletter(String processInstanceId, String reason) {
            return convergedInstances.add(processInstanceId); // 幂等：重复收敛返回 false
        }

        @Override
        public int cancelTimerJobs(UUID tenantId, String processDefinitionId) {
            cancelledTimerDefinitions.add(processDefinitionId);
            return 2;
        }

        @Override
        public Optional<org.flowable.engine.history.HistoricProcessInstance> rawHistoricInstance(
                UUID tenantId, String processInstanceId) { return Optional.empty(); }
    }

    /** 台账 fake：内存幂等键。 */
    public static class FakeLedger implements FlowDeploymentLedger {
        public final Map<String, FlowDeploymentRecord> records = new ConcurrentHashMap<>();
        public final List<FlowDeploymentRecord> inserted = new ArrayList<>();

        private static String key(UUID tenantId, UUID appId, UUID releaseId, String flowId) {
            return tenantId + "|" + appId + "|" + releaseId + "|" + flowId;
        }

        @Override
        public FlowDeploymentRecord insert(FlowDeploymentRecord record) {
            records.put(key(record.tenantId(), record.appId(), record.releaseId(), record.flowId()), record);
            inserted.add(record);
            return record;
        }

        @Override
        public Optional<FlowDeploymentRecord> find(UUID tenantId, UUID appId, UUID releaseId, String flowId) {
            return Optional.ofNullable(records.get(key(tenantId, appId, releaseId, flowId)));
        }

        @Override
        public List<FlowDeploymentRecord> listByRelease(UUID tenantId, UUID appId, UUID releaseId) {
            List<FlowDeploymentRecord> found = new ArrayList<>();
            for (FlowDeploymentRecord r : records.values()) {
                if (r.tenantId().equals(tenantId) && r.appId().equals(appId)
                        && r.releaseId().equals(releaseId)) {
                    found.add(r);
                }
            }
            return found;
        }
    }

    /** active release bundle fake（document JSON 直注）。 */
    public static class FakeBundles implements ActiveReleaseFlowBundle {
        public UUID releaseId = UUID.randomUUID();
        public JsonNode document;
        public Map<String, String> flowHashes = new HashMap<>();
        public boolean noPointer;

        @Override
        public ReleaseBundle load(UUID appId) {
            if (noPointer || document == null) return null;
            return new ReleaseBundle(releaseId, document, flowHashes);
        }
    }

    /** webhook 仓 fake：内存行集。 */
    public static class FakeHooks implements FlowWebhookRepository {
        public final Map<UUID, FlowWebhook> rows = new ConcurrentHashMap<>();

        @Override
        public FlowWebhook insert(FlowWebhook hook) {
            rows.put(hook.id(), hook);
            return hook;
        }

        @Override
        public Optional<FlowWebhook> findById(UUID tenantId, UUID appId, UUID id) {
            FlowWebhook h = rows.get(id);
            if (h == null || h.deletedAt() != null || !h.tenantId().equals(tenantId)
                    || !h.appId().equals(appId)) {
                return Optional.empty();
            }
            return Optional.of(h);
        }

        @Override
        public Optional<FlowWebhook> findByIdForIngress(UUID appId, UUID id) {
            FlowWebhook h = rows.get(id);
            if (h == null || h.deletedAt() != null || !h.appId().equals(appId)) {
                return Optional.empty();
            }
            return Optional.of(h);
        }

        @Override
        public List<FlowWebhook> listByApp(UUID tenantId, UUID appId, long limit, long offset) {
            return rows.values().stream()
                    .filter(h -> h.deletedAt() == null && h.tenantId().equals(tenantId)
                            && h.appId().equals(appId))
                    .sorted(java.util.Comparator.comparing(FlowWebhook::createdAt).reversed())
                    .skip(offset).limit(limit).toList();
        }

        @Override
        public long countByApp(UUID tenantId, UUID appId) {
            return listByApp(tenantId, appId, Long.MAX_VALUE, 0).size();
        }

        @Override
        public boolean updateSecret(UUID tenantId, UUID appId, UUID id, String newSecretHash) {
            FlowWebhook h = rows.get(id);
            if (h == null || h.deletedAt() != null) return false;
            rows.put(id, new FlowWebhook(h.id(), h.tenantId(), h.appId(), h.flowId(), h.name(),
                    newSecretHash, h.enabled(), h.createdBy(), h.createdAt(), java.time.Instant.now(),
                    java.time.Instant.now(), null));
            return true;
        }

        @Override
        public boolean softDelete(UUID tenantId, UUID appId, UUID id) {
            FlowWebhook h = rows.get(id);
            if (h == null || h.deletedAt() != null) return false;
            rows.put(id, new FlowWebhook(h.id(), h.tenantId(), h.appId(), h.flowId(), h.name(),
                    h.secretHash(), h.enabled(), h.createdBy(), h.createdAt(), h.updatedAt(),
                    h.lastRotatedAt(), java.time.Instant.now()));
            return true;
        }
    }
}
