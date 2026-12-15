package dev.dimlu.core.flow.infra;

import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.JsonNode;

import dev.dimlu.core.flow.port.ActiveReleaseFlowBundle;
import dev.dimlu.core.pointer.port.PointerRepository;
import dev.dimlu.core.release.application.ReleaseService;
import dev.dimlu.core.release.domain.Release;
import dev.dimlu.core.release.port.ReleaseRepository;

/**
 * bundle 读取适配器（流程域）：复用 ReleaseService.readBundle 唯一验签边界
 * （kid/schemaHash/signature，P1 §6.4.2）；flowHashes 是 bundle 内容字段（随签名冻结）。
 */
@Component
public class FlowReleaseBundleAdapter implements ActiveReleaseFlowBundle {

    private final PointerRepository pointers;
    private final ReleaseRepository releases;
    private final ReleaseService releaseService;

    public FlowReleaseBundleAdapter(PointerRepository pointers, ReleaseRepository releases,
                                    ReleaseService releaseService) {
        this.pointers = pointers;
        this.releases = releases;
        this.releaseService = releaseService;
    }

    @Override
    public ReleaseBundle load(UUID appId) {
        return pointers.findByApp(appId)
                .flatMap(p -> releases.findById(p.releaseId()))
                .map(r -> bundleOf(appId, r))
                .orElse(null);
    }

    private ReleaseBundle bundleOf(UUID appId, Release release) {
        var bundle = releaseService.readBundle(appId, release.releaseNo()).bundle();
        return new ReleaseBundle(release.id(), bundle.ir(), bundle.flowHashes());
    }
}
