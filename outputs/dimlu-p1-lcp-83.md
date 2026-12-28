# Dimlu P1 接续记录：后端快照与编辑器首屏

**结论：#82 后端快照补验完成；#83 历史性能归因完成。#80 单槽仍阻断，#81 真实浏览器验收尚未执行，生产 NO-GO 不变。**

## #82：后端制品与补验

- [原始 Maven 日志](e2e80/backend-snapshot-tests.log)：7 个测试类，24 项实际执行，0 失败、0 错误、0 跳过，`BUILD SUCCESS`（18.721 秒）。另有 1 项会连接非回环地址的 PostgreSQL 超时用例未选中，不是运行中跳过，也没有修改测试。
- 同一专用 JAR 哈希复核一致：`bb471bdb1209cced22def62f98551df42db2805907ac039cee09c6f2b970b938`。覆盖 Draft ETag/CAS、内存发布链、回环 S3 测试等，不证明实际 PostgreSQL/RustFS 或 Chrome Workbench。

## #83：两份 Lighthouse 原始报告支持什么

| 指标                    |    5189 历史构建 | 5191 对比度复测构建 |
| --------------------- | -----------: | -----------: |
| 模拟 LCP（门槛 ≤2,500 ms）  |     5,532 ms |     4,792 ms |
| 模拟 TBT                |     1,238 ms |     1,271 ms |
| 本机 trace 观察 LCP       |       729 ms |       749 ms |
| 观察分段：文档 TTFB / 文本渲染等待 |   4 / 724 ms |   9 / 739 ms |
| 审计归到主包的两条最长任务         | 721 / 617 ms | 781 / 590 ms |

- 两次请求 `/editor`，Lighthouse `finalDisplayedUrl` 均为 `/editor/page/purchases`，最大内容元素均为「从采购明细到金额校验…」采购说明段落。5189 的 P1 V1 是独立的键盘走查样本，不能拿来解释 Lighthouse 的采集数据。
- 两份都使用 Lighthouse 13.6.0 移动端模拟。模拟值用于本次门槛判断，观察分段描述本机 trace，不能混算。两次构建不同、主机基准指数分别为 1805/1538、各只有一次采样；不把 5,532 到 4,792 ms 当成优化收益。
- 这两个样本优先调查主包执行和画布首绘，而非给 LCP 图片加预加载：这里的 LCP 是文字，不是图片。长任务只归因到各自的 `main-*.js`，不能据此断言具体函数、两条任务都在 LCP 前，或直接由它们造成 LCP 超标。包体积、未执行字节与 CPU 热点不互换。
- 原始证据：[5189 Lighthouse JSON](../evidence/p1/production-readiness-20261202/nonfunctional/business-page/lighthouse-editor-5189.json)、[5191 Lighthouse JSON](../evidence/p1/production-readiness-20261202/nonfunctional/business-page/lighthouse-editor-5191-newbuild.json)。关键字段：`metrics`、`lcp-breakdown-insight`、`bootup-time`、`long-tasks`、`configSettings`。

## 接续条件

1. [#80 裁决](../evidence/p1/E2E80-RoleVerdict.md)：`outputs/e2e80/dist/index.html` 仍缺失。未重试被执行策略拦截的构建，未生成凭据、未创建或启动服务。待具备获准的隔离构建和进程托管条件，再核验当前专用前端、同源 API 与真实存储。无需补发测试密钥，也不把单槽授权扩大到蓝绿或生产。
2. #81 以真实后端复验 Workbench V1 → 仅保存 V2 仍显示 V1 → 发布激活 V2 后显示 V2，兼测首次导入后错误清除和未发布应用负例。P1 无服务端列表接口，列表 P95 适用性待确认；没有证明 Redis HIT 的请求，不报缓存命中 P95。
3. 性能复测固定页面数据、制品、浏览器和节流参数，从冷缓存重复采样。保留同次 Chrome 原始 trace、JS 调用栈和配套 sourcemap；先定位 LCP 附近的渲染与脚本执行，再决定是否改代码。

本轮只更新交接与证据记录；未改产品或测试代码，未重跑浏览器或改判门禁。

