package dev.dimlu.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.InputStream;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import dev.dimlu.core.app.application.AppService;
import dev.dimlu.core.app.domain.App;
import dev.dimlu.core.common.api.BusinessException;
import dev.dimlu.core.common.api.GlobalExceptionHandler;
import dev.dimlu.core.common.context.TenantContext;
import dev.dimlu.core.common.json.StructuralValidator;
import dev.dimlu.core.draft.api.DraftController;
import dev.dimlu.core.draft.application.DraftImportService;
import dev.dimlu.core.draft.application.DraftService;
import dev.dimlu.core.draft.domain.Draft;
import dev.dimlu.core.draft.port.DraftRepository;

/**
 * D-01 回归：ETag 必须是 RFC7232 带引号的 "vN"（AC-02 / §4.2 #3 / §4.1）；
 * 抽出的 ETag 原样回传作 If-Match：版本匹配 -> 200，过期 -> 409 + currentVersion；
 * 解析侧同时兼容带引号（规范）与裸值（向后兼容）。
 */
class DraftEtagTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private DraftService service;
    private Fakes.FakeDrafts drafts;
    private AppService appService;
    private UUID appId;

    @BeforeEach
    void setUp() {
        TenantContext.set(UUID.randomUUID(), UUID.randomUUID(), "etag-test");
        Fakes.FakeApps apps = new Fakes.FakeApps();
        apps.insert(new App(UUID.randomUUID(), null, "demo", "演示", "active", 0, 0, 1));
        appId = apps.data.keySet().iterator().next();
        appService = new AppService(apps, new Fakes.FakePointers());
        drafts = new Fakes.FakeDrafts();
        service = new DraftService(drafts, appService, new StructuralValidator());
    }

    private JsonNode fixture(String name) throws Exception {
        try (InputStream in = getClass().getResourceAsStream("/fixtures/" + name)) {
            return mapper.readTree(in);
        }
    }

    // ---- parseIfMatch: 规范带引号 + 裸值兼容 ----

    @Test
    void parseIfMatchAcceptsQuotedCanonicalForm() {
        assertEquals(1L, service.parseIfMatch("\"v1\""));
        assertEquals(12L, service.parseIfMatch("\"v12\""));
    }

    @Test
    void parseIfMatchAcceptsBareForBackwardCompat() {
        assertEquals(1L, service.parseIfMatch("v1"));
        assertEquals(9L, service.parseIfMatch("v9"));
        assertEquals(3L, service.parseIfMatch("  \"v3\"  ")); // trim + 引号
    }

    @Test
    void parseIfMatchRejectsGarbage() {
        assertThrows(BusinessException.class, () -> service.parseIfMatch("abc"));
        assertThrows(BusinessException.class, () -> service.parseIfMatch("\"v\""));
        assertThrows(BusinessException.class, () -> service.parseIfMatch(null));
    }

    @Test
    void etagEmitterIsQuoted() {
        assertEquals("\"v1\"", DraftService.etag(1));
        assertEquals("\"v7\"", DraftService.etag(7));
    }

    // ---- 服务层：抽出 ETag 原样回传 ----

    @Test
    void quotedEtagRoundTripMatchesThenStaleYieldsConflict() throws Exception {
        var s1 = service.save(appId, 1L, fixture("page-one.json"));
        assertEquals("\"v1\"", DraftService.etag(s1.version()));       // 输出带引号
        long v1 = service.parseIfMatch(DraftService.etag(s1.version())); // 抽出即回传

        // 带引号 ETag 原样回传、版本匹配 -> 成功推进到 v2
        var s2 = service.save(appId, v1, fixture("page-two.json"));
        assertEquals(2L, s2.version());

        // 再拿旧 ETag "v1"（现已是过期版本）-> 409 + currentVersion=2
        long stale = service.parseIfMatch("\"v1\"");
        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.save(appId, stale, fixture("page-one.json")));
        assertEquals("REVISION_CONFLICT", ex.error().name());
        assertEquals(2L, ((Map<?, ?>) ex.data()).get("currentVersion"));
        // document 逐字节不变（AC-03）
        assertEquals(s2.documentHash(), service.get(appId).documentHash());
    }

    // ---- 控制器层：真实 HTTP ETag 头 ----

    @Test
    void putAndGetEmitQuotedEtagHeader() throws Exception {
        DraftService real = new DraftService(drafts, appService, new StructuralValidator());
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new DraftController(real, mock(DraftImportService.class), Fakes.envRoleAuthorizer()))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        String body = "{\"schema\":" + mapper.writeValueAsString(fixture("page-one.json")) + "}";

        // PUT 首次保存 -> ETag: "v1"
        mvc.perform(put("/api/v1/apps/{appId}/draft", appId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("If-Match", "\"v1\"")
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"v1\""));

        // GET -> ETag: "v1"
        mvc.perform(get("/api/v1/apps/{appId}/draft", appId))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"v1\""));

        // 抽出上面的 ETag 原样回传作 If-Match（当前 v1，匹配）-> 200 -> ETag: "v2"
        mvc.perform(put("/api/v1/apps/{appId}/draft", appId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("If-Match", DraftService.etag(1))
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"v2\""));

        // 旧 ETag "v1" 回传 -> 409（过期）
        mvc.perform(put("/api/v1/apps/{appId}/draft", appId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("If-Match", "\"v1\"")
                        .content(body))
                .andExpect(status().isConflict());
    }
}
