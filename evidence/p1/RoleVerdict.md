# RoleVerdict — Dimlu P1 最小发布闭环独立验收

```
verdict: fail

blocking:
  - 违反项: AC-02 / P1-SPEC §4.2 #3 / §4.1 —— PUT draft 返回 ETag 必须为 "v<n>"（带双引号）
    证据: dimlu-core/src/main/java/dev/dimlu/core/draft/api/DraftController.java:50 与 :66
          `.header(HttpHeaders.ETAG, "v" + result.version())` 无引号；
          curl 原始头 evidence/p1/put-headers.txt → `ETag: v1$`（cat -A）；
          按 §11 step5 原样脚本执行 evidence/p1/etag-contract.log → 抽得 ETAG=[v4]，
          回传 If-Match: v4 → HTTP=400 VALIDATION_FAILED（期望 409 REVISION_CONFLICT）
    期望: ETag: "v1"；使服务端 parseIfMatch（DraftService.java:38-44 正则 "v\\d+"）
          能解析自己返回的 ETag，§11 step5 得到 409 + currentVersion，AC-02 达标
    为何阻断: 本文件开头签名「规格即契约」；§11 是完成定义（DoD：§11 全绿 + AC-01…26
          全通过）。ETag 带引号正是 §11 step5 脚本能回传成功的前提——awk 取到的 $2
          含引号时 If-Match 才合法。AC-02 明确写 ETag: "v<n>"。当前 DoD 不绿。
          前端 versionFromETag 宽松正则 + 自造 "vN" 绕过了该缺陷，掩盖了契约破坏，
          但「UI 有 workaround」不构成 AC 达标的证据。
    复现: evidence/p1/repro-D01.sh

advisory:
  - 建议项: 交付前补一次备份恢复演练并留痕
    理由: AC-25 要求；scripts/restore/ 脚本存在但无演练输出记录
  - 建议项: 拆分或显式豁免 packages/editor/project-storage.ts（535 行）
    理由: 超 AC-24 的 300 行上限；系本次改造的既有文件，需主理人裁决
  - 建议项: serverDraft 开通前补 apps 客户端（§4.2 #1/#2）与 appKey→UUID 映射
    理由: 前端 appId 为 application-N 字符串，后端 {appId} 绑定 UUID；默认 flag 关闭故 P1 不触发
  - 建议项: Lighthouse/P95 性能项本次未验，交付说明需点名
    理由: 本次范围外；「未检查」不等于「通过」
  - 建议项: G 系列 UI 门禁 5/20 存量技术债单独立项
    理由: emoji/硬编码色/圆角/字号均非 P1 新增（P1 新文件已专项验证零 emoji）

evidence:
  - artifact_ref: evidence/p1/mvn-test.log, line: 末段, 说明: mvn test 13/13, BUILD SUCCESS
  - artifact_ref: evidence/p1/npm-test.log, line: 末段, 说明: 176 文件/2451 通过/3 skipped, exit 0
  - artifact_ref: evidence/p1/npm-build.log, line: 末段, 说明: tsc+vite build exit 0
  - artifact_ref: evidence/p1/gates-engineering-backend-p0.log, line: 全文, 说明: 后端 E01-E38 38 PASS, P0 零命中, AC-26 达标
  - artifact_ref: evidence/p1/gate-adjudication.md, line: §2/§3, 说明: E29/E30/E33 误报裁决理由；G 系列存量判定
  - artifact_ref: evidence/p1/contract-table.md, line: 全文, 说明: 11 API 逐条对照，9 条一致，0 条前端调了后端没有
  - artifact_ref: evidence/p1/state-machine-review.md, line: 全文, 说明: 4 允许/7 禁止转换全部符合
  - artifact_ref: evidence/p1/e2e-full.log, line: 全文, 说明: §11 happy path + 幂等重放 + 同 target 短路全过
  - artifact_ref: evidence/p1/e2e-errors.log, line: 全文, 说明: AC-03 冲突 409+currentVersion；AC-04 422+issues
  - artifact_ref: evidence/p1/e2e-import.log, line: 全文, 说明: AC-20 导入 409 带双方 hash；AC-21 重放 200 noop
  - artifact_ref: evidence/p1/etag-contract.log, line: 全文, 说明: D-01 复现——§11 step5 得 400 而非 409
  - artifact_ref: evidence/p1/failfast.log, line: 末段, 说明: AC-17 缺 env 启动失败并指名 dimlu.tenant-id
  - artifact_ref: evidence/p1/backend-run.log, line: RUSTFS_PROBE 段, 说明: 7 必需能力全 true，AnonymousGetDenied=true（AC-18/19）
  - artifact_ref: evidence/p1/QA-REPORT.md, line: 全文, 说明: 完整质量报告与生产就绪评级（总档 Bronze）
```

## 覆盖四态（review-protocol 必填）

| 检查面 | 状态 | 说明 |
|---|---|---|
| 后端 mvn test / build | 检查过无问题 | 独立执行，13/13 |
| 前端 npm test / build | 检查过无问题 | 独立执行，2451 通过 |
| 11 API 契约对照 | 发现未解决 | D-01 ETag（其余一致）|
| 状态机 4 允许/7 禁止 | 检查过无问题 | 读代码 + JUnit + E2E |
| 安全（tenant 注入/fail-fast/日志/匿名探测）| 检查过无问题 | 后端 E 门禁 P0 零 + curl + DB 查 6 表单租户 |
| 前端可见性（三选一/导入提示/会话挂载）| 检查过无问题 | 读源码 + DOM 测试 8+3 例 |
| 工程门禁全仓 E29/E30/E33 | 已修并复检（判误报）| 写清为何安全，未删规则未加 ignore |
| AC-25 备份演练 | 未检查 | 未执行，脚本存在；advisory |
| 性能 Lighthouse/P95 | 未检查 | 本次范围外，交付说明点名 |
| G 系列 UI 门禁 | 检查过无问题（非 P1 新增范围）| 5/20，均为存量；P1 新文件零 emoji/零 skip |
