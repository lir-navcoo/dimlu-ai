# ADR-0014: 扩展安全走「编译期四道闸门」，扩展物料纯渲染禁直连 API

- 状态：**已接受（主理人 2026-12-15 签字，全按倾向）**
- 日期：2026-12-15
- 决策者：首席架构师 高见远（提议）；主理人 2026-12-15 签字采纳（§16 #4 全按倾向 A）

## 背景

第三方扩展代码进入宿主浏览器 = XSS / 供应链 / 越权三类风险。项目现状：P3 已锁定 TS 语义权威 + node sidecar 编译门禁（`CompileGateContract` 唯一签发 `gate_result` 取值集与 compiler 白名单，Java 不复刻规则）；C7 已锁定 API Key 凭据 + `TenantContext` 三态 + 14 端点开放面 + 限流/审计；C2 双 `data.mode`。E30（危险 HTML）、E07/E27（密钥泄露）、E09（越权）均为既有 P0 门禁。

若扩展物料自行 `fetch` 数据 API 或读凭据，会绕过租户隔离、限流、审计三道既有防线；若用运行时校验兜底内部调用，则违反 runtime-defensive「跨信任域才校验、同进程内部信类型」纪律。

## 决定

我们将采用**四道闸门 defense in depth**：①编译期静态审查——新增 extension policy 规则集（`E-EXT-01..10`，含禁 eval/网络/存储/未消毒 HTML、capabilities 仅 render、许可证非 GPL、codeHash 一致、type 不碰撞、图标锁 `lucide-react`），走 TS 权威 + node sidecar 同一门禁链、Java 只做 structural 校验；②allowlist + lockfile 版本锁定；③bundle 签名 + codeHash 运行时比对；④供应链许可证门禁。扩展物料为**纯渲染**：只通过宿主 `useBinding()`/props 拿数据，禁 `fetch`/XHR/WebSocket/API client/tenant/token 访问，不纳入 C7 开放面、不引入新主体。T1 不做 iframe 沙箱（代码已构建期审查、同源产物，信任等同 builtin），并诚实声明 T2 沙箱未实现。

## 后果

- 变容易的：安全边界落在构建期（发布即拦截），不用在渲染运行时做防御性校验；完整复用既有 P0 门禁与 P3 门禁链；不绕过租户/限流/审计；图标/文案不引入 AI 味与混用风险。
- 变困难的：扩展只能显示宿主喂给它的 data，不能自主取数；真正不可信第三方（需要沙箱）不支持；扩展作者要遵守 policy（validate 阶段就会被拦）。
- 引出的新决策：①是否接受「扩展纯渲染、不能自主取数」（§16 #4 用户过目）；②若未来要「扩展可读写业务数据」，须先做 C4 RBAC 再开新 ADR 定义 `capabilities=data` 的授权与审计（本批明确不做，禁止先开后补）。

## 备选方案

| 方案 | 为什么没选 |
|---|---|
| 扩展可直连数据/开放 API（受控开放） | 绕过 TenantContext/限流/审计；C4 RBAC 未做，无角色可裁；凭据与越权面扩大 |
| 运行时沙箱 + 运行时校验兜内部调用 | 违反「跨信任域才校验」纪律，噪音掩盖真实缺陷；沙箱与渲染链集成难、B 无消费者 |
| 仅靠 npm/许可证治理，不做编译期 policy | eval/网络/存储等危险调用无法被 npm 治理发现，XSS 面敞开 |

## 关联决策（2026-12-28 勘误补记，不修改原文）

- 上游：ADR-0012（构建期包形态）、ADR-0013（codeHash 内容寻址）、`packages/extension-sdk/src/policy/source.ts` AST policy。
- 同批：ADR-0012 / ADR-0013；契约全文 = `docs/specs/P4-SPEC-EXTENSIBILITY.md` §安全边界（E-EXT-01..04）。
- 下游：全局评审 F-03（AST policy 归一化与 CLI 递归扫描修复，`4a3b579`）。
