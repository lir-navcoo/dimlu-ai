# Dimlu P1 验收进展

2026-11-30 · 本轮复核记录，不是最终验收裁决。

**结论：P1 暂不能通过验收。** D-01 已独立黑盒验收通过；后续全量前后端测试与构建已有复跑结果。真实浏览器闭环、完整恢复复演和工程门禁仍缺有效证据。

| 检查项 | 状态 | 可复核依据 |
|---|---|---|
| D-01：Draft ETag 与并发写入 | 已通过 | 历史独立黑盒证据：响应 `ETag: "v1"`、`"v2"`；重放 `"v1"` 得到 409 和 `currentVersion=2`；最终内容保持 V2。见 `evidence/p1/d01-reverify-20261130/`。 |
| 前端定向测试 | 本轮 39/39 | `npm test -- tests/publish-workflow.test.ts tests/draft-conflict.test.ts tests/api-client.test.ts tests/app-identity.test.ts tests/published-runtime-host.test.tsx`，退出码 0。 |
| 后端发布链测试 | 本轮 6/6 | `mvn -B -ntp -f dimlu-core/pom.xml -Dtest=PublishChainTest test`，退出码 0。覆盖幂等键重复与冲突，不替代真实 API 或浏览器验收。 |
| 前端全量和构建 | 全量复跑通过，3 项跳过 | `npm test`：178 个文件通过，2,462 项通过。并行首跑 1 项在 15 秒超时；单用例与全量独占复跑均通过，未调阈值。`npm run build -- --outDir dist-p1-verify-203533` 通过类型检查与构建，有 chunk 大小告警。 |
| 后端全量 | 19/19 | `mvn -B -ntp -f dimlu-core/pom.xml test`：0 失败、0 错误、0 跳过。 |
| §11.2：编辑、发布与工作台 | 阻塞，功能用例未执行 | 隔离前端首页和入口模块 200，隔离后端 `UP`，同源代理以只读测试 UUID 返回 `404 NOT_FOUND`（请求 ID `qa112-lead-proxy-readonly`）。新浏览器标签在应用与同源静态示例上均未提供可见内容。接续检查仅发现 WorkBuddy 内置浏览器；独立静态对照页 HTTP 200、标题正常，但返回空 DOM，320×240 JPEG 也报 10 MiB 上限。前后端验收端口当前未监听，对照服务已停止。未创建、保存或发布应用。 |
| AC-25：完整隔离恢复 | 阻塞，生产恢复能力未证明 | 原证据证明 PostgreSQL 物理基础备份和归档 WAL 重放；原 RustFS 归档仅含目录，GET 读回不是完整 §11.1。新脚本未在获准的 Python 3.10+ 环境实跑；运维预审因模型服务繁忙未完成，无新证据。见 `evidence/p1/AC25-RoleVerdict-28.md`。 |
| 工程门禁与规格证据 | 只读归因完成；正式门禁未执行 | `evidence/p1/gates-engineering-p0.log` 可复核：453 文件，25 个 P0 命中（E29=13、E30=11、E33=1）；2,289 文件轮次只有摘要，没有逐条输出。E33 唯一可复核命中 `src/api/release.ts:1` 是出站客户端，不能据此判定后端缺陷。现有工具的扫描边界和 §9 证据解析还需修正；暂无有效 P0 零命中或证据命中率结果。 |

## 下一步

1. 接入可操作的浏览器，按 `evidence/p1/browser-112-blocked-20261130/HANDOFF.md` 仅对隔离环境验收：发布 V1 后显示 V1；只保存 V2 仍显示 V1；发布 V2 后才显示 V2。保留页面与 Network 证据，核对真实 UUID、Pointer、bundle，并验证无映射时不回退到本地草稿。
2. 在获准的 Python 3.10+ 环境运行 `dimlu-core/scripts/restore/ac25_drill.py`，确认联合 RPO ≤5 分钟、RTO ≤30 分钟，并取得对象字节核对及完整恢复后 §11.1 日志。
3. 在获准的 Python 环境留存基线后，修正文件收集、E33 入站/出站分类和 §9 的 26 条 AC 证据统计，再由 QA 独立复跑（#33）。P0 零命中、证据命中率 ≥80%、§11.1/§11.2 与 AC-01 至 AC-26 齐备后，才作 P1 终裁（#26）。

本轮同步了 `PROJECT_STATE.md` 和项目工作记录，并将 #33 加入 #26 的前置依赖。未改产品实现或 API 契约，未操作共享 `8080`，未清理旧缓存或历史证据。
