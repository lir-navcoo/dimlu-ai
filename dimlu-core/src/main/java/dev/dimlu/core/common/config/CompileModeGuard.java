package dev.dimlu.core.common.config;

import java.net.URI;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 编译模式守卫（P3-SPEC §6.1 契约 C4 / §8 / AC-02）：
 * dimlu.compile.mode 取值 ∉ {structural, node} -> 启动失败指名字段（E18）；
 * mode=node：DIMLU_P3_COMPILER_URL（dimlu.compile.compiler-url）必填且为 http/https 绝对地址，
 * 超时参数必须为正数——缺失/非法启动失败，不生成默认值；
 * mode=structural：compiler-url 与超时不校验（§8「允许配置了但未启用」）。
 */
@Component
public class CompileModeGuard {

    private static final Logger log = LoggerFactory.getLogger(CompileModeGuard.class);

    /** 已解析的编译模式；双模式装配按此分派（§6.1）。 */
    public enum Mode { STRUCTURAL, NODE }

    private final Mode mode;

    public CompileModeGuard(DimluProperties props) {
        String raw = props.getCompile() == null || props.getCompile().getMode() == null
                ? "structural" : props.getCompile().getMode().trim();
        switch (raw) {
            case "structural" -> {
                this.mode = Mode.STRUCTURAL;
                log.info("compile.mode=structural（P3-SPEC §6.1 默认兜底）");
            }
            case "node" -> {
                this.mode = Mode.NODE;
                requireCompilerSettings(props.getCompile());
            }
            default -> throw new IllegalStateException(
                    "dimlu.compile.mode 取值非法（只允许 structural 或 node）: dimlu.compile.mode");
        }
    }

    private static void requireCompilerSettings(DimluProperties.Compile compile) {
        String url = compile.getCompilerUrl();
        if (url == null || url.isBlank()) {
            throw new IllegalStateException(
                    "compile.mode=node 要求 DIMLU_P3_COMPILER_URL 必填（P3-SPEC §8 / AC-02），不生成默认值");
        }
        try {
            URI parsed = URI.create(url.trim());
            boolean absoluteHttp = ("http".equals(parsed.getScheme()) || "https".equals(parsed.getScheme()))
                    && parsed.getHost() != null;
            if (!absoluteHttp) throw new IllegalArgumentException("not an absolute http/https URL");
        } catch (RuntimeException bad) {
            throw new IllegalStateException(
                    "DIMLU_P3_COMPILER_URL 非法（须为 http/https 绝对地址，如 http://dimlu-compiler:9100）"
                            + ": dimlu.compile.compiler-url");
        }
        if (compile.getConnectTimeoutMs() <= 0 || compile.getReadTimeoutMs() <= 0) {
            throw new IllegalStateException(
                    "编译服务连接/读取超时必须为正整数（§7.1 预算 1000/3000ms）: dimlu.compile.connect-timeout-ms / read-timeout-ms");
        }
    }

    public Mode mode() {
        return mode;
    }
}
