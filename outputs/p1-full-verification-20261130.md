# Dimlu P1 全量验证记录

2026-11-30 · 本轮覆盖单元/组件测试、后端测试以及前端生产构建，不是 P1 终裁。

| 验证 | 命令 | 最终结果 |
|---|---|---|
| 前端全量（复跑） | `npm test` | 退出码 0；178 个测试文件通过，2,462 项通过，3 项跳过，约 156 秒。 |
| 后端全量 | `mvn -B -ntp -f dimlu-core/pom.xml test` | 退出码 0；19 项通过，0 失败、0 错误、0 跳过。 |
| 类型检查与前端构建 | `npm run build -- --outDir dist-p1-verify-203533` | 退出码 0；TypeScript 检查和 Vite 构建通过，仍有压缩后 chunk 大于 500 kB 的体积告警。构建产物写入独立目录，未替换既有输出。 |

## 首轮超时及复跑

- 首次全量前端测试与 Maven/构建在同一轮调度，最终 2,461 项通过、1 项失败、3 项跳过。唯一失败是 `tests/project-storage-app.test.tsx:179` 的保存失败恢复用例触发了 15 秒超时（无断言失败报告）。
- `npm test -- tests/project-storage-app.test.tsx -t 'keeps write failures visible' --maxWorkers=1` 单跑通过，该用例约 5.2 秒。
- 随后不并行启动 Maven 或构建，按原配置重跑完整 `npm test`；该文件全部 7 项通过。没有修改用例、跳过项或超时阈值。首轮超时没有稳定复现，未确认根因。

## 仍未完成

- §11.2 真实浏览器验收：本轮浏览器列表仍只发现内置浏览器；未启动隔离服务或执行 V1/V2 功能用例。需可操作的 Chrome/Edge，再按浏览器交接执行。
- AC-25：未执行完整隔离恢复复演。需获准 Python 3.10+，用真实 PostgreSQL/WAL 与 RustFS 对象恢复，运行恢复后完整 §11.1 并验证 RPO 和 RTO。生产恢复能力未证明。
- 工程门禁：仍需获准的 Python 环境，留存基线、修复扫描和证据统计并复验 P0 零命中及证据命中率 ≥80%。

已同步 `PROJECT_STATE.md` 和 `outputs/p1-acceptance-overview.md`。未修改业务代码或 API，未操作共享 `8080`。**P1 暂不能签收。**
