package dev.dimlu.core.flow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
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

import dev.dimlu.core.common.api.GlobalExceptionHandler;
import dev.dimlu.core.common.config.AuthModeGuard;
import dev.dimlu.core.common.config.DimluProperties;
import dev.dimlu.core.common.context.TenantContext;
import dev.dimlu.core.flow.api.FlowWebhookIngressController;
import dev.dimlu.core.flow.application.FlowDeclarationService;
import dev.dimlu.core.flow.application.FlowRateLimiter;
import dev.dimlu.core.flow.application.FlowTriggerService;
import dev.dimlu.core.flow.application.FlowWebhookService;
import dev.dimlu.core.flow.infra.FlowDeclarationSchemaValidator;

/**
 * Webhook 入站面契约（P4-SPEC-ORCHESTRATION §8.2 / #34）：
 * 触发前提统一 404 不泄漏存在性、错 secret 401、限流 429 带 Retry-After（QA P1-1/E38）、
 * 非 JSON 载荷 422 结构化信封（QA P2-1/§7.2）、载荷上限、env 模式 404。
 * 管理面（#31–33）契约见 FlowWebhookApiTest。
 */
class FlowWebhookIngressApiTest {

    private static final UUID TENANT = UUID.randomUUID();
    private static final UUID USER = UUID.randomUUID();
    private static final UUID APP = UUID.randomUUID();

    private FlowFakes.FakeHooks hooksRepo;
    private FlowFakes.FakeEngine engine;
    private FlowTriggerService triggers;
    private FlowWebhookService service;
    private MockMvc ingress;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        hooksRepo = new FlowFakes.FakeHooks();
        FlowFakes.FakeBundles bundles = new FlowFakes.FakeBundles();
        bundles.document = FlowFakes.document("""
                {"schemaVersion":"0.1.0","extensions":{"dimlu:flows":{"schemaVersion":"0.1.0","flows":[
                  {"id":"inbound","title":"入站","trigger":{"type":"webhook"},"steps":[]}]}}}""");
        var declarations = new FlowDeclarationService(bundles, new FlowDeclarationSchemaValidator());
        engine = new FlowFakes.FakeEngine();
        engine.nextInstanceId = "run";
        triggers = new FlowTriggerService(declarations, engine);
        service = new FlowWebhookService(hooksRepo, triggers);
        ingress = ingressOf(new FlowRateLimiter(redisWith(1L)));
        TenantContext.set(TENANT, USER, "req-webhook-ingress");
    }

    private MockMvc ingressOf(FlowRateLimiter limiter) {
        return MockMvcBuilders.standaloneSetup(
                        new FlowWebhookIngressController(service, triggers, limiter, jwtGuard()))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    private static AuthModeGuard jwtGuard() {
        DimluProperties props = new DimluProperties();
        props.getAuth().setMode("jwt");
        props.getAuth().setJwtSecret("0123456789abcdef".repeat(4));
        return new AuthModeGuard(props);
    }

    private static AuthModeGuard envGuard() {
        DimluProperties props = new DimluProperties();
        props.setTenantId(TENANT);
        props.setUserId(USER);
        props.getAuth().setMode("env");
        return new AuthModeGuard(props);
    }

    @SuppressWarnings("unchecked")
    private static StringRedisTemplate redisWith(long firstHitCount) {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        when(valueOps.increment(anyString())).thenReturn(firstHitCount);
        return redis;
    }

    private record Hook(UUID id, String secret) {}

    private Hook create() throws Exception {
        // 管理面创建走 FlowWebhookApiTest；此处为构造入站前置直接落库（等价语义）
        UUID id = UUID.randomUUID();
        String secret = "ingress-test-secret-0123456789";
        hooksRepo.insert(new dev.dimlu.core.flow.domain.FlowWebhook(id, TENANT, APP, "inbound",
                "入站钩子", dev.dimlu.core.auth.application.TokenGenerator.sha256Hex(secret), true,
                USER, java.time.Instant.now(), java.time.Instant.now(), null, null));
        return new Hook(id, secret);
    }

    @Test
    void ingressUnknownHookOrWrongSecretIs404Then401() throws Exception {
        UUID ghost = UUID.randomUUID();
        ingress.perform(post("/api/v1/hooks/{app}/{id}", APP, ghost)
                        .header("X-Hook-Secret", "whatever").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isNotFound());
        Hook hook = create();
        ingress.perform(post("/api/v1/hooks/{app}/{id}", APP, hook.id())
                        .header("X-Hook-Secret", "wrong").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());
        ingress.perform(post("/api/v1/hooks/{app}/{id}", APP, hook.id())
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized()); // 缺头与不符同形
    }

    /** QA P2-1：非 JSON content-type / 解析失败 → 422 结构化信封（§7.2 #34，不再 415/400）。 */
    @Test
    void ingressNonJsonPayloadIs422StructuredEnvelope() throws Exception {
        Hook hook = create();
        // 非 JSON content-type（原为 Spring 默认 415）
        ingress.perform(post("/api/v1/hooks/{app}/{id}", APP, hook.id())
                        .header("X-Hook-Secret", hook.secret())
                        .contentType(MediaType.TEXT_PLAIN).content("not-json"))
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.data[0].code").value("invalid"));
        // 合法 content-type 但体非法（原为通用 400）
        ingress.perform(post("/api/v1/hooks/{app}/{id}", APP, hook.id())
                        .header("X-Hook-Secret", hook.secret())
                        .contentType(MediaType.APPLICATION_JSON).content("{broken"))
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    /** QA P1-1：#34 限流 429 必带 Retry-After 头（E38/§7.2）。 */
    @Test
    void webhookRateLimit429CarriesRetryAfterHeader() throws Exception {
        Hook hook = create();
        // 第 31 次起拒绝（30/min/hook）
        MockMvc blocked = ingressOf(new FlowRateLimiter(redisWith(31L)));
        blocked.perform(post("/api/v1/hooks/{app}/{id}", APP, hook.id())
                        .header("X-Hook-Secret", hook.secret())
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.data.scope").value("flow-webhook"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .header().string("Retry-After",
                                org.hamcrest.Matchers.matchesPattern("^[1-9][0-9]*$")));
    }

    @Test
    void ingressAcceptsObjectPayloadAndReturnsRunId() throws Exception {
        Hook hook = create();
        String body = ingress.perform(post("/api/v1/hooks/{app}/{id}", APP, hook.id())
                        .header("X-Hook-Secret", hook.secret())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"orderId\":42,\"nested\":{\"a\":1}}"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.data.processInstanceId").isNotEmpty())
                .andReturn().getResponse().getContentAsString();
        assertThat(body).contains("processInstanceId");
        // $trigger.body 注入：启动变量含载荷原文（供 w1 步骤 $path 引用）
        assertThat(String.valueOf(engine.startedVariables.get(0).get("trigger")))
                .contains("\"orderId\":42");
    }

    @Test
    void ingressRejectsNonObjectPayload() throws Exception {
        Hook hook = create();
        ingress.perform(post("/api/v1/hooks/{app}/{id}", APP, hook.id())
                        .header("X-Hook-Secret", hook.secret())
                        .contentType(MediaType.APPLICATION_JSON).content("[1,2,3]"))
                .andExpect(status().is4xxClientError());
    }

    @Test
    void ingressRejectsPayloadBeyondDepthFiveOr64KB() throws Exception {
        Hook hook = create();
        String deep = "{\"a\":" + "{\"b\":".repeat(5) + "1" + "}".repeat(5) + "}";
        ingress.perform(post("/api/v1/hooks/{app}/{id}", APP, hook.id())
                        .header("X-Hook-Secret", hook.secret())
                        .contentType(MediaType.APPLICATION_JSON).content(deep))
                .andExpect(status().is4xxClientError());
        String big = "{\"blob\":\"" + "x".repeat(70 * 1024) + "\"}";
        ingress.perform(post("/api/v1/hooks/{app}/{id}", APP, hook.id())
                        .header("X-Hook-Secret", hook.secret())
                        .contentType(MediaType.APPLICATION_JSON).content(big))
                .andExpect(status().is4xxClientError());
    }

    @Test
    void envModeBlocksIngressWith404() throws Exception {
        Hook hook = create();
        MockMvc envIngress = MockMvcBuilders.standaloneSetup(
                        new FlowWebhookIngressController(service, triggers,
                                new FlowRateLimiter(redisWith(1L)), envGuard()))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        envIngress.perform(post("/api/v1/hooks/{app}/{id}", APP, hook.id())
                        .header("X-Hook-Secret", hook.secret())
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isNotFound());
    }
}
