package dev.dimlu.core.release.domain;

import com.fasterxml.jackson.databind.JsonNode;

/** CompiledBundle（§6.4）：P1 ir 直通 ApplicationSchema，capabilities 恒为 []。 */
public record CompiledBundle(
        int bundleVersion,
        String irFormat,
        JsonNode ir,
        String schemaHash,
        String compilerVersion,
        String diagnosticsDigest,
        JsonNode diagnostics,
        JsonNode capabilities,
        String signature) {}
