package dev.dimlu.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import dev.dimlu.core.app.api.AppController;
import dev.dimlu.core.app.application.AppService;
import dev.dimlu.core.app.domain.App;
import dev.dimlu.core.common.api.GlobalExceptionHandler;
import dev.dimlu.core.common.context.TenantContext;
import dev.dimlu.core.pointer.domain.DeploymentPointer;

/**
 * P2 #13/#14 目录改名与删除（P2-SPEC §3.2 / AC-P2-05~10）：
 * If-Match 与 expectedVersion 二取一、CAS 409 + currentVersion、title 空白 422、
 * DELETE 软删 app+pointer 同事务且重复删除 404 无二次副作用、越权统一 404。
 * 真实 DB 行为（tenant 注入 / CAS UPDATE）由 Mapper SQL + E09 门禁覆盖；
 * 内存端口按同一语义模拟（Fakes 注释）。
 */
class AppDirectoryMutationApiTest {

    private final UUID tenant = UUID.randomUUID();
    private final UUID user = UUID.randomUUID();

    private Fakes.FakeApps apps;
    private Fakes.FakePointers pointers;
    private AppService appService;
    private MockMvc appsMvc;

    @BeforeEach
    void setUp() {
        TenantContext.set(tenant, user, "directory-mutation-test");
        apps = new Fakes.FakeApps();
        pointers = new Fakes.FakePointers();
        appService = new AppService(apps, pointers);
        appsMvc = MockMvcBuilders.standaloneSetup(new AppController(appService, Fakes.envRoleAuthorizer()))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    private UUID createApp(String appKey) {
        return appService.create(appKey, "title-" + appKey).id();
    }

    // ---- AC-P2-05：CAS 成功 -> title 更新、version+1、返回 ETag ----

    @Test
    void patchWithIfMatchBumpsVersionAndReturnsEtag() throws Exception {
        UUID appId = createApp("patch1");

        appsMvc.perform(patch("/api/v1/apps/{appId}", appId)
                        .header("If-Match", "\"v1\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"新名字\"}"))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"v2\""))
                .andExpect(jsonPath("$.data.version").value(2))
                .andExpect(jsonPath("$.data.title").value("新名字"))
                .andExpect(jsonPath("$.data.appKey").value("patch1"));
    }

    @Test
    void patchWithBodyExpectedVersionSucceeds() throws Exception {
        UUID appId = createApp("patch2");

        appsMvc.perform(patch("/api/v1/apps/{appId}", appId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"改名\",\"expectedVersion\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.version").value(2));
    }

    // ---- AC-P2-06：CAS 不符 -> 409 + currentVersion，title 逐字节不变 ----

    @Test
    void patchStaleVersionReturns409WithCurrentVersionAndTitleUnchanged() throws Exception {
        UUID appId = createApp("patch3");
        appService.rename(appId, "第二版", 1L); // version -> 2

        appsMvc.perform(patch("/api/v1/apps/{appId}", appId)
                        .header("If-Match", "\"v1\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"并发写\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REVISION_CONFLICT"))
                .andExpect(jsonPath("$.data.currentVersion").value(2));

        assertEquals("第二版", appService.get(appId).title());
    }

    // ---- AC-P2-07：If-Match 与 expectedVersion 同时出现且不一致 -> 400 ----

    @Test
    void patchInconsistentInputsReturns400() throws Exception {
        UUID appId = createApp("patch4");

        appsMvc.perform(patch("/api/v1/apps/{appId}", appId)
                        .header("If-Match", "\"v1\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"x\",\"expectedVersion\":2}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    void patchWithoutEitherInputReturns400() throws Exception {
        UUID appId = createApp("patch5");

        appsMvc.perform(patch("/api/v1/apps/{appId}", appId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"x\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    void patchBlankTitleReturns422() throws Exception {
        UUID appId = createApp("patch6");

        appsMvc.perform(patch("/api/v1/apps/{appId}", appId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"   \",\"expectedVersion\":1}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    // ---- AC-P2-04：越权统一 404（内存端口按拦截器同语义过滤，真实注入由 E09 门禁覆盖） ----

    @Test
    void crossTenantAppIsUniformlyNotFoundForPatchAndDelete() throws Exception {
        UUID foreignTenant = UUID.randomUUID();
        UUID foreignAppId = UUID.randomUUID();
        apps.insert(new App(foreignAppId, foreignTenant, "foreign", "外部", "active", 0, 0, 1));

        appsMvc.perform(patch("/api/v1/apps/{appId}", foreignAppId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"越权\",\"expectedVersion\":1}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));

        appsMvc.perform(delete("/api/v1/apps/{appId}", foreignAppId))
                .andExpect(status().isNotFound());
    }

    // ---- AC-P2-09/10：DELETE 软删 + 幂等（重复删除 404，无二次副作用） ----

    @Test
    void deleteSoftDeletesAppAndPointerThenSecondDeleteIs404() throws Exception {
        UUID appId = createApp("del1");
        UUID releaseId = UUID.randomUUID();
        pointers.insert(new DeploymentPointer(UUID.randomUUID(), appId, releaseId, 1L,
                Instant.now(), user));

        appsMvc.perform(delete("/api/v1/apps/{appId}", appId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.appId").value(appId.toString()));

        // 同事务副作用：指针已软删（真实事务由 AppService @Transactional + E04 门禁保证）
        assertTrue(pointers.findByApp(appId).isEmpty());

        // 列表不再包含该 app（deleted_at IS NULL 过滤）
        appsMvc.perform(get("/api/v1/apps").param("appKey", "del1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(0));

        // AC-P2-10：重复删除 -> 404，不产生二次副作用
        appsMvc.perform(delete("/api/v1/apps/{appId}", appId))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }
}
