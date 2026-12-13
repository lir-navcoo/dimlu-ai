package dev.dimlu.core.release.port;

import java.util.Set;

import dev.dimlu.core.common.json.StructuralValidator;

/**
 * P3 编译门禁契约常量（P3-SPEC §6.3 契约 C5 / §12-4）：
 * gate_result 取值集扩展与 compiler_version 白名单的唯一签发地。
 * 白名单是代码常量（版本锚定纪律），升级走发版，不开 env 白名单。
 */
public final class CompileGateContract {

    /** node 编译 sidecar 的声明版本（P3-SPEC §5.2 / AC-07）；不在白名单 = 视为不可用。 */
    public static final String NODE_COMPILER_VERSION = "node-0.1.0";

    /** compiler_version 白名单（代码常量，§12-4）：按 compilerVersion 校验而非按本机模式（§9.5）。 */
    public static final Set<String> ALLOWED_COMPILER_VERSIONS =
            Set.of(StructuralValidator.COMPILER_VERSION, NODE_COMPILER_VERSION);

    /** gate_result 取值集（契约 C5）：structural-pass ∪ deep-pass；其余一律 422 gate_failed。 */
    public static final String GATE_STRUCTURAL_PASS = "structural-pass";
    public static final String GATE_DEEP_PASS = "deep-pass";
    public static final Set<String> ACCEPTED_GATE_RESULTS = Set.of(GATE_STRUCTURAL_PASS, GATE_DEEP_PASS);

    private CompileGateContract() {}

    /**
     * 由 CompileResult 的 compilerVersion 推导 gate_result（AC-07）：
     * node-0.1.0 -> deep-pass（深度门禁已通过），structural-0.1.0 -> structural-pass。
     * 前置条件：compilerVersion 已通过白名单校验（RevisionService），否则编程错误。
     */
    public static String gateResultFor(String compilerVersion) {
        if (NODE_COMPILER_VERSION.equals(compilerVersion)) return GATE_DEEP_PASS;
        if (StructuralValidator.COMPILER_VERSION.equals(compilerVersion)) return GATE_STRUCTURAL_PASS;
        throw new IllegalStateException("compiler version not whitelisted: " + compilerVersion);
    }

    /** 发布守卫（AC-10）：deep-pass 蕴含 structural 已通过（node 序列步骤 1 在前），接受不降门槛。 */
    public static boolean isAcceptableGateResult(String gateResult) {
        return gateResult != null && ACCEPTED_GATE_RESULTS.contains(gateResult);
    }
}
