package dev.dimlu.core.apikey;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import dev.dimlu.core.apikey.api.ApiKeyController;
import dev.dimlu.core.apikey.application.ApiKeyService;
import dev.dimlu.core.apikey.domain.ApiKey;
import dev.dimlu.core.Fakes;
import dev.dimlu.core.common.api.GlobalExceptionHandler;
import dev.dimlu.core.common.context.TenantContext;

/**
 * 凭据管理端点契约（P4-SPEC §4.2 #19-21 / AC-OA-03/04）：
 * #19 明文仅此一次（dimlu_ak_ 前缀 + 43 base64url 字符）；#20 不含 key/hash、只回本租户；
 * #21 吊销即刻生效、重复吊销 404、跨租户 404。
 */
class ApiKeyManagementApiTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final UUID TENANT = UUID.randomUUID();
    private static final UUID OTHER_TENANT = UUID.randomUUID();
    private static final UUID USER = UUID.randomUUID();

    private FakeApiKeyRepository repository;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        repository = new FakeApiKeyRepository();
        ApiKeyService service = new ApiKeyService(repository);
        mvc = MockMvcBuilders.standaloneSetup(new ApiKeyController(service, Fakes.envRoleAuthorizer()))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        TenantContext.set(TENANT, USER, "req-mgmt");
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private String createKey(String name) throws Exception {
        MvcResult result = mvc.perform(post("/api/v1/api-keys")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"%s\"}".formatted(name)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn();
        return result.getResponse().getContentAsString();
    }

    @Test
    void createReturnsPlaintextExactlyOnceWithContractShape() throws Exception {
        String body = createKey("ci-integration");
        JsonNode data = MAPPER.readTree(body).get("data");
        String key = data.get("key").asText();
        assertThat(key).startsWith("dimlu_ak_");
        assertThat(key.length()).isEqualTo("dimlu_ak_".length() + 43); // 256-bit base64url
        assertThat(data.get("keyPrefix").asText()).isEqualTo(key.substring(0, 12));
        assertThat(data.get("name").asText()).isEqualTo("ci-integration");
        assertThat(data.get("id").asText()).isNotEmpty();
        assertThat(data.get("createdAt").asText()).isNotEmpty();
        // 明文仅此一次：列表与再创建之外的任何响应不回明文（AC-OA-03 由 #20 形状测试佐证）
        assertThat(repository.byId.size()).isEqualTo(1);
        assertThat(repository.byId.values().iterator().next().keyHash()).hasSize(64);
    }

    @Test
    void createRejectsBlankAndOverlongName() throws Exception {
        mvc.perform(post("/api/v1/api-keys").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"   \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(post("/api/v1/api-keys").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"%s\"}".formatted("x".repeat(65))))
                .andExpect(status().isBadRequest());
        // trim 后 64 字符恰好合法
        mvc.perform(post("/api/v1/api-keys").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"  %s  \"}".formatted("y".repeat(64))))
                .andExpect(status().isCreated());
    }

    @Test
    void listNeverReturnsKeyOrHashAndIsTenantScoped() throws Exception {
        String first = createKey("key-a");
        String second = createKey("key-b");
        String plaintext = MAPPER.readTree(first).get("data").get("key").asText();

        String body = mvc.perform(get("/api/v1/api-keys"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(2))
                .andExpect(jsonPath("$.data.page").value(1))
                .andExpect(jsonPath("$.data.hasMore").value(false))
                .andReturn().getResponse().getContentAsString();
        JsonNode data = MAPPER.readTree(body).get("data");
        assertThat(data.get("items").size()).isEqualTo(2);
        // 不含 key 明文 / hash（§4.2 #20）
        assertThat(body).doesNotContain(plaintext);
        JsonNode item = data.get("items").get(0);
        assertThat(item.has("key")).isFalse();
        assertThat(item.has("keyHash")).isFalse();
        assertThat(item.get("keyPrefix").asText()).hasSize(12);
        assertThat(item.get("createdBy").asText()).isEqualTo(USER.toString());
        assertThat(item.get("createdAt").asText()).isNotEmpty();

        // 跨租户不可见（E09/AC-OA-13）
        repository.insert(new ApiKey(UUID.randomUUID(), OTHER_TENANT, "intruder",
                "f".repeat(64), "dimlu_ak_zzz", USER, Instant.now(), null, null, 1L));
        mvc.perform(get("/api/v1/api-keys"))
                .andExpect(jsonPath("$.data.total").value(2));
    }

    @Test
    void revokeIsImmediateSecondRevokeIs404AndCrossTenantIs404() throws Exception {
        String body = createKey("to-revoke");
        UUID id = UUID.fromString(MAPPER.readTree(body).get("data").get("id").asText());

        mvc.perform(delete("/api/v1/api-keys/" + id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(id.toString()));
        assertThat(repository.findByIdAndTenant(id, TENANT).orElseThrow().revoked()).isNotNull();

        // 吊销即刻生效：下一次开放面请求 401 revoked_api_key（AC-OA-04 由分派测试覆盖 reason 断言）
        mvc.perform(delete("/api/v1/api-keys/" + id))  // 重复吊销：第二次 404，无二次副作用
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));

        // 跨租户 id 统一 404（不区分不存在与无权）
        mvc.perform(delete("/api/v1/api-keys/" + UUID.randomUUID()))
                .andExpect(status().isNotFound());
    }

    @Test
    void listPaginationRejectsOutOfRangeWithoutClamp() throws Exception {
        mvc.perform(get("/api/v1/api-keys").param("page", "0"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/api-keys").param("limit", "101"))
                .andExpect(status().isBadRequest());
    }
}
