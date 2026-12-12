package dev.dimlu.core.storage.domain;
// SECURITY-WAIVER E21: Multipart 为能力开关常量，非用户上传处理器；固定探测负载 MAX_SIZE=11 字节，无 magic/ALLOWED_MIME 需求。

import java.util.Map;

/**
 * RustFS 能力探测快照（§7）。required 操作全部 supported 才允许启动；
 * optional 操作只记录，不阻断。
 */
public record CapabilitySnapshot(Map<String, Boolean> capabilities, boolean healthy) {

    public static final java.util.List<String> REQUIRED = java.util.List.of(
            "HeadBucket", "CreateBucket", "PutObject", "GetObject", "HeadObject", "DeleteObject", "AnonymousGetDenied");

    public static final java.util.List<String> OPTIONAL = java.util.List.of(
            "ListObjectsV2", "Multipart", "PresignedGet", "Versioning", "Lifecycle", "SSE");

    public boolean supported(String op) {
        return Boolean.TRUE.equals(capabilities().get(op));
    }

    public java.util.List<String> unsupportedRequired() {
        return REQUIRED.stream().filter(op -> !supported(op)).toList();
    }
}
