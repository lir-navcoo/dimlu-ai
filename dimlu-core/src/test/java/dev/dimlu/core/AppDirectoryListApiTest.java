package dev.dimlu.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import dev.dimlu.core.app.api.AppController;
import dev.dimlu.core.app.application.AppService;
import dev.dimlu.core.common.api.GlobalExceptionHandler;
import dev.dimlu.core.common.context.TenantContext;

/**
 * P2 #12 目录列表（P2-SPEC §3.2 / AC-P2-01/02/03）：
 * 分页形状 {items,total,page,limit,hasMore}、越界 400 不 clamp、created_at DESC、appKey 精确过滤。
 * 真实 DB 行为（tenant 注入 / jsonb_array_length / LIMIT-OFFSET）由 Mapper SQL + E09 门禁覆盖；
 * 内存端口按同一语义模拟（Fakes 注释）。
 */
class AppDirectoryListApiTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final UUID tenant = UUID.randomUUID();
    private final UUID user = UUID.randomUUID();

    private Fakes.FakeApps apps;
    private AppService appService;
    private MockMvc appsMvc;

    @BeforeEach
    void setUp() {
        TenantContext.set(tenant, user, "directory-list-test");
        apps = new Fakes.FakeApps();
        appService = new AppService(apps, new Fakes.FakePointers());
        appsMvc = MockMvcBuilders.standaloneSetup(new AppController(appService, Fakes.envRoleAuthorizer()))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    private UUID createApp(String appKey) {
        return appService.create(appKey, "title-" + appKey).id();
    }

    private JsonNode dataOf(MvcResult result) throws Exception {
        return mapper.readTree(result.getResponse().getContentAsString()).path("data");
    }

    // ---- AC-P2-01：默认分页 + 响应形状 ----

    @Test
    void listDefaultReturnsPaginatedShapeWithVersion() throws Exception {
        createApp("a1");
        createApp("a2");

        appsMvc.perform(get("/api/v1/apps"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.total").value(2))
                .andExpect(jsonPath("$.data.page").value(1))
                .andExpect(jsonPath("$.data.limit").value(20))
                .andExpect(jsonPath("$.data.hasMore").value(false))
                .andExpect(jsonPath("$.data.items.length()").value(2))
                .andExpect(jsonPath("$.data.items[0].version").value(1))
                .andExpect(jsonPath("$.data.items[0].appId").isNotEmpty())
                .andExpect(jsonPath("$.data.items[0].pageCount").value(0));
    }

    @Test
    void listPaginatesWithHasMoreComputedFromTotal() throws Exception {
        for (int i = 1; i <= 5; i++) createApp("k" + i);

        appsMvc.perform(get("/api/v1/apps").param("page", "2").param("limit", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(5))
                .andExpect(jsonPath("$.data.items.length()").value(2))
                .andExpect(jsonPath("$.data.hasMore").value(true));

        appsMvc.perform(get("/api/v1/apps").param("page", "3").param("limit", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.hasMore").value(false));
    }

    // ---- AC-P2-02：越界 400，不静默 clamp ----

    @Test
    void limitAbove100Returns400NotClamped() throws Exception {
        appsMvc.perform(get("/api/v1/apps").param("limit", "101"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        appsMvc.perform(get("/api/v1/apps").param("limit", "0"))
                .andExpect(status().isBadRequest());
        appsMvc.perform(get("/api/v1/apps").param("page", "0"))
                .andExpect(status().isBadRequest());
        appsMvc.perform(get("/api/v1/apps").param("limit", "abc"))
                .andExpect(status().isBadRequest());
    }

    // ---- 排序：created_at DESC（等价本地加入顺序） ----

    @Test
    void listSortedByCreatedAtDesc() throws Exception {
        UUID idA = createApp("sa");
        UUID idB = createApp("sb");
        UUID idC = createApp("sc");
        // 显式错开 created_at，消除同一毫秒的不稳定排序
        apps.createdAtByApp.put(idA, Instant.parse("2026-01-01T00:00:00Z"));
        apps.createdAtByApp.put(idB, Instant.parse("2026-01-02T00:00:00Z"));
        apps.createdAtByApp.put(idC, Instant.parse("2026-01-03T00:00:00Z"));

        MvcResult result = appsMvc.perform(get("/api/v1/apps")).andExpect(status().isOk()).andReturn();
        JsonNode items = dataOf(result).path("items");
        assertEquals("sc", items.get(0).path("appKey").asText());
        assertEquals("sb", items.get(1).path("appKey").asText());
        assertEquals("sa", items.get(2).path("appKey").asText());
    }

    // ---- appKey 精确过滤：命中 0 条返回空列表，不是 404 ----

    @Test
    void appKeyFilterExactMatchAndMissReturnsEmptyListNot404() throws Exception {
        createApp("exact-key");

        appsMvc.perform(get("/api/v1/apps").param("appKey", "exact-key"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.items[0].appKey").value("exact-key"));

        appsMvc.perform(get("/api/v1/apps").param("appKey", "no-such-key"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(0))
                .andExpect(jsonPath("$.data.items").isEmpty());
    }

    // ---- P2-SPEC §3.3 向后兼容增量：既有端点响应新增 version 字段 ----

    @Test
    void createAndGetIncludeVersionField() throws Exception {
        appsMvc.perform(post("/api/v1/apps")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"appKey\":\"compat\",\"title\":\"名称\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.version").value(1));

        UUID appId = apps.byKey.get("compat");
        appsMvc.perform(get("/api/v1/apps/{appId}", appId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.version").value(1));
    }
}
