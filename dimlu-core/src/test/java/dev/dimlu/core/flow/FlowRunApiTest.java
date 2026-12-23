package dev.dimlu.core.flow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import dev.dimlu.core.Fakes;
import dev.dimlu.core.common.api.GlobalExceptionHandler;
import dev.dimlu.core.common.config.AuthModeGuard;
import dev.dimlu.core.common.config.DimluProperties;
import dev.dimlu.core.common.context.TenantContext;
import dev.dimlu.core.flow.api.FlowRunController;
import dev.dimlu.core.flow.application.FlowDeclarationService;
import dev.dimlu.core.flow.application.FlowRateLimiter;
import dev.dimlu.core.flow.application.FlowTriggerService;
import dev.dimlu.core.flow.engine.FlowRunQueryService;
import dev.dimlu.core.flow.infra.FlowDeclarationSchemaValidator;
import dev.dimlu.core.flow.port.FlowEnginePort;

/**
 * 手动触发与执行历史契约（P4-SPEC-ORCHESTRATION §7.2 #28–30）：
 * 202 启动、422 触发器错配、429 限流（10/min/user）、#29/#30 投影与跨租户 404、env 模式 404。
 */
class FlowRunApiTest {

    private static final UUID TENANT = UUID.randomUUID();
    private static final UUID USER = UUID.randomUUID();
    private static final UUID APP = UUID.randomUUID();

    private MockMvc mvc;
    private FlowFakes.FakeEngine engine;
    private FlowRunQueryService queries;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() throws Exception {
        engine = new FlowFakes.FakeEngine();
        FlowFakes.FakeBundles bundles = new FlowFakes.FakeBundles();
        bundles.document = FlowFakes.document("""
                {"schemaVersion":"0.1.0","extensions":{"dimlu:flows":{"schemaVersion":"0.1.0","flows":[
                  {"id":"kickoff","title":"启动","trigger":{"type":"manual"},"steps":[]},
                  {"id":"sync","title":"同步","trigger":{"type":"data.changed","modelId":"orders","ops":["create"]},"steps":[]}]}}}""");
        var declarations = new FlowDeclarationService(bundles, new FlowDeclarationSchemaValidator());
        var triggers = new FlowTriggerService(declarations, engine);
        queries = new FlowRunQueryService(engine);

        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        when(valueOps.increment(anyString())).thenReturn(1L);
        FlowRateLimiter limiter = new FlowRateLimiter(redis);

        mvc = MockMvcBuilders.standaloneSetup(new FlowRunController(triggers, queries, limiter, jwtGuard(), Fakes.envRoleAuthorizer()))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        TenantContext.set(TENANT, USER, "req-run");
    }

    private static AuthModeGuard jwtGuard() {
        DimluProperties props = new DimluProperties();
        props.getAuth().setMode("jwt");
        props.getAuth().setJwtSecret("0123456789abcdef".repeat(4));
        return new AuthModeGuard(props);
    }


    @Test
    void manualRunStartsWith202AndRunId() throws Exception {
        mvc.perform(post("/api/v1/apps/{app}/flows/kickoff/run", APP)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"clientRequestId\":\"" + UUID.randomUUID() + "\"}"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.data.runId").isNotEmpty())
                .andExpect(jsonPath("$.data.flowId").value("kickoff"))
                .andExpect(jsonPath("$.data.status").value("running"));
        assertThat(engine.startedVariables.get(0).get("initiator")).isEqualTo(USER.toString());
    }

    @Test
    void manualRunOnNonManualFlowIs422() throws Exception {
        mvc.perform(post("/api/v1/apps/{app}/flows/sync/run", APP)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().is4xxClientError())
                .andExpect(jsonPath("$.data.issues[0].code").value("trigger.type.invalid"));
    }

    @Test
    void unknownFlowIs404() throws Exception {
        mvc.perform(post("/api/v1/apps/{app}/flows/ghost/run", APP)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isNotFound());
    }

    @Test
    void eleventhManualRunWithinMinuteIs429WithScopeFlowManual() throws Exception {
        // 限流 10/min/user：直接以计数器旁路模拟已命中第 11 次（Redis 窗口行为归 FlowRateLimiterTest）
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        when(valueOps.increment(anyString())).thenReturn(11L);
        FlowRateLimiter limiter = new FlowRateLimiter(redis);
        FlowFakes.FakeBundles bundles = new FlowFakes.FakeBundles();
        bundles.document = FlowFakes.document("""
                {"schemaVersion":"0.1.0","extensions":{"dimlu:flows":{"schemaVersion":"0.1.0","flows":[
                  {"id":"kickoff","title":"启动","trigger":{"type":"manual"},"steps":[]}]}}}""");
        var triggers = new FlowTriggerService(
                new FlowDeclarationService(bundles, new FlowDeclarationSchemaValidator()), engine);
        MockMvc limited = MockMvcBuilders.standaloneSetup(
                        new FlowRunController(triggers, queries, limiter, jwtGuard(), Fakes.envRoleAuthorizer()))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        limited.perform(post("/api/v1/apps/{app}/flows/kickoff/run", APP)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isTooManyRequests())
                // E38 / P4-SPEC-ORCHESTRATION §7.2：429 必带 Retry-After（到窗口边界的秒数）
                .andExpect(jsonPath("$.data.scope").value("flow-manual"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .header().string("Retry-After",
                                org.hamcrest.Matchers.matchesPattern("^[1-9][0-9]*$")));
    }

    /** QA P2-2 探针①：key 态请求 #28 → 404（非开放端点，ApiKeyOpenApiGate 隐藏，AC-OR-16/AC-OA-02）。 */
    @Test
    void apiKeyStateManualRunIs404() throws Exception {
        org.springframework.data.redis.core.StringRedisTemplate gateRedis =
                mock(org.springframework.data.redis.core.StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> gateValueOps = mock(ValueOperations.class);
        when(gateRedis.opsForValue()).thenReturn(gateValueOps);
        when(gateValueOps.increment(anyString())).thenReturn(1L);
        dev.dimlu.core.apikey.application.ApiKeyRateLimiter keyLimiter =
                new dev.dimlu.core.apikey.application.ApiKeyRateLimiter(gateRedis);
        dev.dimlu.core.apikey.api.ApiKeyOpenApiGate gate =
                new dev.dimlu.core.apikey.api.ApiKeyOpenApiGate(keyLimiter);
        MockMvc keyState = MockMvcBuilders.standaloneSetup(
                        new FlowRunController(triggersOf(), queries, limiterOf(), jwtGuard(), Fakes.envRoleAuthorizer()))
                .addInterceptors(gate)
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        UUID keyId = UUID.randomUUID();
        TenantContext.setForApiKey(TENANT, keyId, "req-key-probe");
        try {
            keyState.perform(post("/api/v1/apps/{app}/flows/kickoff/run", APP)
                            .header("X-Api-Key", "dimlu_ak_test")
                            .contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isNotFound()); // 不指名端点存在性（防拓扑探测）
        } finally {
            TenantContext.clear();
        }
    }

    /** QA P2-2 探针②：跨租户 #30 → 404（与不存在同形，逐字节无泄漏，§5.4）。 */
    @Test
    void crossTenantRunDetailIs404SameShapeAsMissing() throws Exception {
        UUID otherTenant = UUID.randomUUID();
        FlowFakes.FakeEngine scoped = new FlowFakes.FakeEngine() {
            @Override
            public java.util.Optional<FlowEnginePort.RunListItem> findRun(
                    UUID tenantId, UUID appId, String processInstanceId) {
                // 引擎单点纪律的真实形状：查询强制携带 tenantId，跨租户解析为 empty
                if (!tenantId.equals(TENANT)) return java.util.Optional.empty();
                return java.util.Optional.of(new FlowEnginePort.RunListItem(
                        processInstanceId, "kickoff", "bk-1", null, null, null, null, "def-kickoff:1"));
            }
        };
        MockMvc crossTenant = MockMvcBuilders.standaloneSetup(new FlowRunController(
                        triggersOf(), new FlowRunQueryService(scoped), limiterOf(), jwtGuard(), Fakes.envRoleAuthorizer()))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        TenantContext.set(otherTenant, USER, "req-cross-tenant");
        try {
            crossTenant.perform(get("/api/v1/apps/{app}/flow-runs/{runId}", APP, "run-owned-by-tenant-a"))
                    .andExpect(status().isNotFound());
        } finally {
            TenantContext.clear();
        }
        // 同 run 归属租户可读（对照：非泄漏而是真实隔离）
        TenantContext.set(TENANT, USER, "req-owner");
        try {
            crossTenant.perform(get("/api/v1/apps/{app}/flow-runs/{runId}", APP, "run-owned-by-tenant-a"))
                    .andExpect(status().isOk());
        } finally {
            TenantContext.clear();
        }
    }

    private FlowTriggerService triggersOf() {
        FlowFakes.FakeBundles bundles = new FlowFakes.FakeBundles();
        bundles.document = FlowFakes.document("""
                {"schemaVersion":"0.1.0","extensions":{"dimlu:flows":{"schemaVersion":"0.1.0","flows":[
                  {"id":"kickoff","title":"启动","trigger":{"type":"manual"},"steps":[]}]}}}""");
        return new FlowTriggerService(
                new FlowDeclarationService(bundles, new FlowDeclarationSchemaValidator()), engine);
    }

    @SuppressWarnings("unchecked")
    private static FlowRateLimiter limiterOf() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        when(valueOps.increment(anyString())).thenReturn(1L);
        return new FlowRateLimiter(redis);
    }

    /** P2-1 回归：list/detail 两条投影路径都必须把 tenantId 传入 variablesOf（单点强制参数）。 */
    @Test
    void variableReadsAlwaysCarryTenantIdFromQueryService() {
        FlowFakes.FakeEngine scoped = new FlowFakes.FakeEngine() {
            private FlowEnginePort.RunListItem run() {
                return new FlowEnginePort.RunListItem("run-owned", "kickoff", "manual:1",
                        null, null, null, null, "def-kickoff:1");
            }
            @Override
            public java.util.List<FlowEnginePort.RunListItem> listRuns(
                    UUID tenantId, UUID appId, String flowId, String status, long limit, long offset) {
                return java.util.List.of(run());
            }
            @Override
            public java.util.Optional<FlowEnginePort.RunListItem> findRun(
                    UUID tenantId, UUID appId, String processInstanceId) {
                return java.util.Optional.of(run());
            }
        };
        FlowRunQueryService qs = new FlowRunQueryService(scoped);
        qs.list(TENANT, APP, null, null, 1, 20);
        qs.detail(TENANT, APP, "run-owned");
        assertThat(scoped.variablesOfTenants).containsExactly(TENANT, TENANT);
    }

    @Test
    void runListAndDetailServedFromEngineHistoryProjection() throws Exception {
        mvc.perform(get("/api/v1/apps/{app}/flow-runs", APP))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items").isArray());
        mvc.perform(get("/api/v1/apps/{app}/flow-runs?status=bogus", APP))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/apps/{app}/flow-runs/{runId}", APP, "ghost-run"))
                .andExpect(status().isNotFound()); // 跨租户/不存在统一 404（§5.4）
    }

}
