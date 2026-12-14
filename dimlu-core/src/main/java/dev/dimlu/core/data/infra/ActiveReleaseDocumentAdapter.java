package dev.dimlu.core.data.infra;

import java.util.Optional;

import com.fasterxml.jackson.databind.JsonNode;

import org.springframework.stereotype.Component;

import dev.dimlu.core.data.port.ActiveReleaseDocumentPort;
import dev.dimlu.core.pointer.port.PointerRepository;
import dev.dimlu.core.release.application.ReleaseService;
import dev.dimlu.core.release.domain.Release;
import dev.dimlu.core.release.port.ReleaseRepository;

/**
 * bundle.document 读取适配器（P4-SPEC-DATA §4.1/§6）：pointer → release → bundle（验签）→ ir(document)。
 * 模型定义随 bundle 不可变；历史 release 按自身快照解析（不读 draft）。
 * 数据行不进 bundle——本适配器只返回 document，不含任何 data_rows（AC-DA-10）。
 */
@Component
public class ActiveReleaseDocumentAdapter implements ActiveReleaseDocumentPort {

    private final PointerRepository pointers;
    private final ReleaseRepository releases;
    private final ReleaseService releaseService;

    public ActiveReleaseDocumentAdapter(PointerRepository pointers, ReleaseRepository releases,
                                        ReleaseService releaseService) {
        this.pointers = pointers;
        this.releases = releases;
        this.releaseService = releaseService;
    }

    @Override
    public JsonNode currentDocument(java.util.UUID appId) {
        return pointers.findByApp(appId)
                .flatMap(p -> releases.findById(p.releaseId()))
                .map(r -> documentOf(appId, r))
                .orElse(null);
    }

    @Override
    public JsonNode documentOfRelease(java.util.UUID appId, java.util.UUID releaseId) {
        Optional<Release> found = releases.findById(releaseId);
        if (found.isEmpty() || !found.get().appId().equals(appId)) return null;
        return documentOf(appId, found.get());
    }

    private JsonNode documentOf(java.util.UUID appId, Release release) {
        // readBundle 内部做唯一验签边界（kid/schemaHash/signature），验签失败抛 422（P1 §6.4.2）
        return releaseService.readBundle(appId, release.releaseNo()).bundle().ir();
    }
}
