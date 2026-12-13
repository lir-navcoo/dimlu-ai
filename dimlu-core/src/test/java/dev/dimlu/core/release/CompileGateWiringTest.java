package dev.dimlu.core.release;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.annotation.UserConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

import dev.dimlu.core.common.config.CompileModeGuard;
import dev.dimlu.core.common.config.DimluProperties;
import dev.dimlu.core.common.json.StructuralValidator;
import dev.dimlu.core.infra.config.CompilerStartupProbe;
import dev.dimlu.core.release.infra.NodeCompileGate;
import dev.dimlu.core.release.infra.StructuralCompileGate;
import dev.dimlu.core.release.port.CompileGatePort;

/**
 * 双模式装配（P3-SPEC §6.1 契约 C4）：
 * structural 为缺省兜底 Bean（matchIfMissing，存量升级零动作）；mode=node 切 NodeCompileGate；
 * 非法取值/缺 URL 启动失败（AC-02）。探测 Runner 仅 node 模式装配（AC-03）。
 */
class CompileGateWiringTest {

    @Configuration
    @EnableConfigurationProperties(DimluProperties.class)
    @Import({CompileModeGuard.class, StructuralValidator.class, StructuralCompileGate.class,
            NodeCompileGate.class, CompilerStartupProbe.class})
    static class WiringConfig {}

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            // DimluProperties 带 @NotBlank signing-secret：runner 无 application.yml，需补齐基础绑定值
            .withPropertyValues("dimlu.signing-active-kid=wiring-v1",
                    "dimlu.signing-secret=wiring-test-secret-0000000000000001")
            .withConfiguration(UserConfigurations.of(WiringConfig.class));

    @Test
    void structuralIsDefaultFallbackBean() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).getBean(CompileGatePort.class).isInstanceOf(StructuralCompileGate.class);
            assertThat(context.getBeansOfType(NodeCompileGate.class)).isEmpty();
            assertThat(context.getBeansOfType(CompilerStartupProbe.class)).isEmpty();
            CompileModeGuard guard = context.getBean(CompileModeGuard.class);
            assertThat(guard.mode()).isEqualTo(CompileModeGuard.Mode.STRUCTURAL);
        });
    }

    @Test
    void nodeModeSwapsGateAndAddsProbe() {
        runner.withPropertyValues("dimlu.compile.mode=node", "dimlu.compile.compiler-url=http://127.0.0.1:1")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).getBean(CompileGatePort.class).isInstanceOf(NodeCompileGate.class);
                    assertThat(context.getBeansOfType(StructuralCompileGate.class)).isEmpty();
                    assertThat(context).hasSingleBean(CompilerStartupProbe.class);
                    CompileModeGuard guard = context.getBean(CompileModeGuard.class);
                    assertThat(guard.mode()).isEqualTo(CompileModeGuard.Mode.NODE);
                });
    }

    @Test
    void illegalModeFailsStartupNamingField() {
        runner.withPropertyValues("dimlu.compile.mode=degraded").run(context -> {
            assertThat(context).hasFailed();
            // BeanCreationException 包裹守卫抛错：真实 SpringApplication 启动同样以此终止（AC-02）
            assertThat(context).getFailure()
                    .hasRootCauseInstanceOf(IllegalStateException.class)
                    .hasStackTraceContaining("dimlu.compile.mode");
        });
    }

    @Test
    void nodeModeWithoutCompilerUrlFailsStartupNamingEnv() {
        runner.withPropertyValues("dimlu.compile.mode=node", "dimlu.compile.compiler-url=")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context).getFailure()
                            .hasRootCauseInstanceOf(IllegalStateException.class)
                            .hasStackTraceContaining("DIMLU_P3_COMPILER_URL");
                });
    }
}
