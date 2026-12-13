package dev.dimlu.core.common.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/**
 * 编译模式守卫矩阵（P3-SPEC §6.1/§8、AC-02、E18）：
 * 非法取值启动失败指名 dimlu.compile.mode；node 模式 DIMLU_P3_COMPILER_URL 必填且 http/https 绝对地址；
 * structural 模式不校验 compiler-url（允许配置了但未启用）。
 */
class CompileModeGuardTest {

    private static DimluProperties props(String mode, String url) {
        DimluProperties props = new DimluProperties();
        props.getCompile().setMode(mode);
        props.getCompile().setCompilerUrl(url);
        return props;
    }

    @Test
    void structuralIsDefaultAndSkipsUrlValidation() {
        assertThat(new CompileModeGuard(new DimluProperties()).mode())
                .isEqualTo(CompileModeGuard.Mode.STRUCTURAL);
        // mode=structural：compiler-url 留空/配了未启用均不校验（§8）
        assertThat(new CompileModeGuard(props("structural", "")).mode())
                .isEqualTo(CompileModeGuard.Mode.STRUCTURAL);
        assertThat(new CompileModeGuard(props("structural", "not-a-url")).mode())
                .isEqualTo(CompileModeGuard.Mode.STRUCTURAL);
    }

    @Test
    void nodeModeWithValidUrlPasses() {
        assertThat(new CompileModeGuard(props("node", "http://dimlu-compiler:9100")).mode())
                .isEqualTo(CompileModeGuard.Mode.NODE);
        assertThat(new CompileModeGuard(props("node", "https://compiler.internal:9100/")).mode())
                .isEqualTo(CompileModeGuard.Mode.NODE);
    }

    @Test
    void illegalModeFailsStartupNamingField() {
        assertThatThrownBy(() -> new CompileModeGuard(props("fail-open", "")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("dimlu.compile.mode");
    }

    @Test
    void nodeModeWithoutUrlFailsNamingEnv() {
        assertThatThrownBy(() -> new CompileModeGuard(props("node", "")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("DIMLU_P3_COMPILER_URL");
        assertThatThrownBy(() -> new CompileModeGuard(props("node", "   ")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("DIMLU_P3_COMPILER_URL");
    }

    @Test
    void nodeModeWithInvalidUrlFails() {
        assertThatThrownBy(() -> new CompileModeGuard(props("node", "not-a-url")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("dimlu.compile.compiler-url");
        assertThatThrownBy(() -> new CompileModeGuard(props("node", "ftp://dimlu-compiler:9100")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("dimlu.compile.compiler-url");
        assertThatThrownBy(() -> new CompileModeGuard(props("node", "http://")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("dimlu.compile.compiler-url");
    }

    @Test
    void nodeModeWithNonPositiveTimeoutsFails() {
        DimluProperties props = props("node", "http://dimlu-compiler:9100");
        props.getCompile().setReadTimeoutMs(0);
        assertThatThrownBy(() -> new CompileModeGuard(props))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("read-timeout-ms");
    }
}
