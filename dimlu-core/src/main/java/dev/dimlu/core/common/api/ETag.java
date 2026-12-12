package dev.dimlu.core.common.api;

import java.util.List;
import java.util.Map;

/**
 * If-Match / ETag 规范形式（P1-SPEC §4.1、AC-02；P2-SPEC §3.1 沿用）：
 * RFC 7232 强校验器 "vN"。解析与输出各只有一个实现，draft 与 app 共用。
 */
public final class ETag {

    private ETag() {}

    /** 规范输出："v<version>"（带双引号）。 */
    public static String format(long version) {
        return "\"v" + version + "\"";
    }

    /**
     * 解析 If-Match -> 版本号。优先接受规范形式 "vN"（前端抽出的 ETag 回传走这条）；
     * 兼容裸值 vN（旧脚本/手测）。非法值 400 VALIDATION_FAILED。
     */
    public static long parse(String ifMatch) {
        if (ifMatch == null) throw invalidIfMatch();
        String raw = ifMatch.trim();
        if (raw.length() >= 2 && raw.startsWith("\"") && raw.endsWith("\"")) {
            raw = raw.substring(1, raw.length() - 1);
        }
        if (!raw.matches("v\\d+")) throw invalidIfMatch();
        return Long.parseLong(raw.substring(1));
    }

    private static BusinessException invalidIfMatch() {
        return BusinessException.badRequest(List.of(Map.of(
                "path", "/If-Match", "code", "invalid", "message",
                "expected If-Match: \"v<version>\"")));
    }
}
