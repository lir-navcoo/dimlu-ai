# ADR-0009: P3 引入 Node 编译 sidecar，修订 P1 部署足迹（5→6 组件）

- 状态：已接受（主理人 2026-12-13 签字；P3-SPEC §12 五项拍板：1/2 用户过目签、3/4/5 架构师可定知会，全按倾向签定。追认只推进状态，不改变任何决策内容）
- 日期：2026-12-13
- 关系：**澄清并修订** ADR-0003「单 JAR」足迹表述；兑现 ADR-0002 决定 2 与其「部署形态」一节原规划（`dimlu-compiler` Node 容器）
- 决策者：首席架构师 高见远（倾向已签，部署足迹变化建议用户过目）
- 适用范围：Dimlu 部署拓扑、编译门禁实现归属、私有化交付清单

## 背景

ADR-0002 确立「语义权威留 TS、状态与引擎权威留 Java」，其决定 2 明确「发布时 Java 调 Node 侧 `POST /internal/compile`，跑同一个 npm 包」，部署形态一节也列出了 `dimlu-compiler` Node.js 容器。但 P1 实际交付时深度规则未做（P1-SPEC §1.2 明确推迟），structural 结构校验在 Java 内即可完成，于是实际部署足迹收敛为 5 组件（单 JAR + PostgreSQL + Redis + RustFS + Nginx），ADR-0003 的「初期物理部署仍是单个 JAR」被自然读成了「整个系统只有一个应用容器」。

P3 兑现深度校验时，这个解读必须被显式纠正：三条深度规则（引用解析、表达式编译、类型收窄）的语义权威是 TS 代码（`packages/schema/validate.ts`、`packages/runtime/*`、materials registry 契约集），ADR-0002 与 P1-SPEC §6.1 双重禁止 Java 复刻。唯一合规路径是让 TS 代码本身在服务端运行——即恢复 ADR-0002 原始规划的 Node 编译单元。

## 决定

1. **新增 `dimlu-compiler` Node sidecar 容器**：仓库根 `dimlu-compiler/` 目录，无状态 HTTP 服务，仅 compose 内网可达（端口 9100，Nginx 不暴露），不连 PG/Redis/RustFS。
2. **足迹表述修订**：「单 JAR」指**后端控制面**单 JAR（不上注册中心/网关/流程引擎拆分，ADR-0003 治理组件纪律不变）；全系统部署足迹由 5 组件修订为 **6 组件**（单 JAR + Node 编译服务 + PostgreSQL + Redis + RustFS + Nginx）。P1-SPEC §0.3 成本约束行随之更新。
3. **运维代价登记**（不藏）：交付清单 +1 服务 +1 健康检查 +2 env；内存预算 +~150MB；启动顺序 Java 探测 node 健康（重试 3 次失败退出，`COMPILER_PROBE` 日志）。
4. **否决的替代方案**（完整记录，防止将来重提）：
   - GraalJS 内嵌 JVM：工具链复杂度最高（TS→JS 构建管线复刻 npm 生态），漂移风险不降反升；
   - Java 托管 Node 子进程：要求宿主机预装 node，破坏「镜像即部署单元」，自造劣化版编排；
   - Java 复刻深度规则：被 ADR-0002 / P1-SPEC §6.1 明令禁止，且 registry 含回调函数无法复刻。
5. **降级语义**：node 不可用 → fail-closed（503 `COMPILE_GATE_UNAVAILABLE`，拒绝冻结/发布，绝不静默降级 structural）。完整权衡见 P3-SPEC §7.2，fail-open 备选及其可观测性入场费一并登记。
6. **irFormat 不变**：本批 ir 仍为 `canonical(document)`、`application-schema@0.1`；application-plan@1 无消费者，不做（孤儿能力纪律）。

## 后果

**变容易的**
- 编译语义只有一份实现（TS），服务端与浏览器逐条对拍可机器验证（golden corpus，ADR-0002 决定 4 落地）
- Java 零新依赖；CompileGatePort 接口缝兑现为双实现切换，端点与前端零改动
- node 无状态无盘，故障只影响低频写路径（冻结/发布），读写路径与已发布应用不受影响

**变困难的**
- 私有化交付清单 5→6 组件，部署文档、健康检查、内存预算都要多一段
- 多一跳内网 HTTP（冻结/发布时 +≤3s 超时预算），多一个需要盯的进程
- 多一份 JS↔Java 消息契约（`POST /internal/compile` 请求/响应），要与 CompileResult 字段保持同步

**引出的新决策**
- application-plan@1 IR 下沉：触发条件 = workbench 渲染器需要解释产物而非文档；届时回 P3-SPEC §2.3 补签
- fail-open 若被用户改拍：必须补 degraded 诊断写入 + 健康暴露（P3-SPEC §7.2 登记的入场费）

## 关联决策

- ADR-0002：本 ADR 是其决定 2 与部署形态一节的**兑现**，不推翻任何内容
- ADR-0003：本 ADR 澄清「单 JAR」的指代范围并修订足迹表述；治理组件渐进启用纪律不变
- `docs/specs/P3-SPEC-NODECOMPILE.md`：契约细节（端点、issue 码表、AC）的唯一签发地
- P1-SPEC §0.3 成本约束行、AC-22：随本 ADR 修订/兑现

> 本文件为决策记录。状态改为「已接受」后不得修改；改变主意请新建 ADR 并标注取代关系。
