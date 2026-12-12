package dev.dimlu.core;

import static org.junit.jupiter.api.Assertions.assertNotNull;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import dev.dimlu.core.app.api.AppController;
import dev.dimlu.core.draft.api.DraftController;
import dev.dimlu.core.pointer.api.PointerController;
import dev.dimlu.core.release.api.ReleaseController;
import dev.dimlu.core.revision.api.RevisionController;
import dev.dimlu.core.storage.api.StorageProbeController;

/** Spring 上下文装配冒烟测试：验证所有 Controller/端口 Bean 无冲突、依赖方向正确。 */
@SpringBootTest
@ActiveProfiles("test")
class ContextWiringTest {

    @Autowired AppController appController;
    @Autowired DraftController draftController;
    @Autowired RevisionController revisionController;
    @Autowired ReleaseController releaseController;
    @Autowired PointerController pointerController;
    @Autowired StorageProbeController storageController;

    @Test
    void allControllersWired() {
        assertNotNull(appController);
        assertNotNull(draftController);
        assertNotNull(revisionController);
        assertNotNull(releaseController);
        assertNotNull(pointerController);
        assertNotNull(storageController);
    }
}
