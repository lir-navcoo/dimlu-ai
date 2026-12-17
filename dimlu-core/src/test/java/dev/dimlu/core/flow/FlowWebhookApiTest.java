package dev.dimlu.core.flow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import dev.dimlu.core.Fakes;
import dev.dimlu.core.common.api.GlobalExceptionHandler;
import dev.dimlu.core.common.config.AuthModeGuard;
import dev.dimlu.core.common.config.DimluProperties;
import dev.dimlu.core.common.context.TenantContext;
import dev.dimlu.core.flow.api.FlowWebhookController;
import dev.dimlu.core.flow.api.FlowWebhookIngressController;
import dev.dimlu.core.flow.application.FlowDeclarationService;
import dev.dimlu.core.flow.application.FlowRateLimiter;
import dev.dimlu.core.flow.application.FlowTriggerService;
import dev.dimlu.core.flow.application.FlowWebhookService;
import dev.dimlu.core.flow.infra.FlowDeclarationSchemaValidator;

/**
 * Webhook 凭据管理面契约（P4-SPEC-ORCHESTRATION §8.2 / #31–33）：
 * secret 单向存储+明文一次性（AC-OR-11）、轮换即时生效、软删重删 404、env 模式 404。
 * 入站面（#34）契约见 FlowWebhookIngressApiTest。
 */
class FlowWebhookApiTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final UUID TENANT = UUID.randomUUID();
    private static final UUID USER = UUID.randomUUID();
    private static final UUID APP = UUID.randomUUID();

    private FlowFakes.FakeHooks hooksRepo;
    private FlowWebhookService service;
    private FlowTriggerService triggers;
    private MockMvc manage;
    private MockMvc envManage;
    private MockMvc ingress;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        hooksRepo = new FlowFakes.FakeHooks();
        FlowFakes.FakeBundles bundles = new FlowFakes.FakeBundles();
        bundles.document = FlowFakes.document("""
                {"schemaVersion":"0.1.0","extensions":{"dimlu:flows":{"schemaVersion":"0.1.0","flows":[
                  {"id":"inbound","title":"入站","trigger":{"type":"webhook"},"steps":[]},
                  {"id":"manual","title":"手动","trigger":{"type":"manual"},"steps":[]}]}}}""");
        var declarations = new FlowDeclarationService(bundles, new FlowDeclarationSchemaValidator());
        FlowFakes.FakeEngine engine = new FlowFakes.FakeEngine();
        engine.nextInstanceId = "run";
        triggers = new FlowTriggerService(declarations, engine);
        service = new FlowWebhookService(hooksRepo, triggers);

        FlowRateLimiter limiter = new FlowRateLimiter(allowedRedis());

        manage = MockMvcBuilders.standaloneSetup(
                        new FlowWebhookController(service, jwtGuard(), Fakes.envRoleAuthorizer()))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        envManage = MockMvcBuilders.standaloneSetup(
                        new FlowWebhookController(service, envGuard(), Fakes.envRoleAuthorizer()))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        ingress = MockMvcBuilders.standaloneSetup(
                        new FlowWebhookIngressController(service, triggers, limiter, jwtGuard()))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        TenantContext.set(TENANT, USER, "req-webhook");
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
    private static StringRedisTemplate allowedRedis() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        when(valueOps.increment(anyString())).thenReturn(1L);
        return redis;
    }

    private record Hook(UUID id, String secret) {}

    private Hook create() throws Exception {
        String body = manage.perform(post("/api/v1/apps/{app}/flow-webhooks", APP)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"flowId\":\"inbound\",\"name\":\"外部回调\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.secret").isNotEmpty())
                .andReturn().getResponse().getContentAsString();
        JsonNode data = MAPPER.readTree(body).get("data");
        return new Hook(UUID.fromString(data.get("id").asText()), data.get("secret").asText());
    }

    @Test
    void createReturnsSecretExactlyOnceAndListOmitsSecret() throws Exception {
        Hook hook = create();
        assertThat(hooksRepo.rows.get(hook.id()).secretHash())
                .isEqualTo(dev.dimlu.core.auth.application.TokenGenerator.sha256Hex(hook.secret()));
        String list = manage.perform(get("/api/v1/apps/{app}/flow-webhooks", APP))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(list).doesNotContain(hook.secret()).doesNotContain("secret\"");
    }

    @Test
    void createForNonWebhookFlowIs422() throws Exception {
        manage.perform(post("/api/v1/apps/{app}/flow-webhooks", APP)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"flowId\":\"manual\",\"name\":\"错配\"}"))
                .andExpect(status().is4xxClientError())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.data.issues[0].code").value("trigger.type.invalid"));
    }

    @Test
    void rotateReplacesSecretImmediately() throws Exception {
        Hook hook = create();
        String body = manage.perform(post("/api/v1/apps/{app}/flow-webhooks/{id}/rotate", APP, hook.id()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.secret").isNotEmpty())
                .andReturn().getResponse().getContentAsString();
        String newSecret = MAPPER.readTree(body).get("data").get("secret").asText();
        assertThat(newSecret).isNotEqualTo(hook.secret());
        // 旧 secret 立即失效：ingress 401；新 secret 通过
        ingress.perform(post("/api/v1/hooks/{app}/{id}", APP, hook.id())
                        .header("X-Hook-Secret", hook.secret())
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());
        ingress.perform(post("/api/v1/hooks/{app}/{id}", APP, hook.id())
                        .header("X-Hook-Secret", newSecret)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isAccepted());
    }

    @Test
    void deleteIsGuardedAndIdempotently404() throws Exception {
        Hook hook = create();
        manage.perform(delete("/api/v1/apps/{app}/flow-webhooks/{id}", APP, hook.id()))
                .andExpect(status().isOk());
        manage.perform(delete("/api/v1/apps/{app}/flow-webhooks/{id}", APP, hook.id()))
                .andExpect(status().isNotFound());
    }

    @Test
    void envModeBlocksManagementWith404() throws Exception {
        create();
        envManage.perform(get("/api/v1/apps/{app}/flow-webhooks", APP))
                .andExpect(status().isNotFound());
    }
}
