# #96 共享构建产物真实浏览器 smoke RoleVerdict（QA）

- 任务：#96 对共享树合入后构建产物做真实浏览器 Monaco smoke，关闭 #95「合入后未重测浏览器」advisory
- 授权：主理人依「卡住问题按最优方案」正式授权；工作区 D:/Projects/dimlu-ai
- 构建：`outputs/shared-dompurify-94-build/`，63 文件，manifest SHA-256 `4de46c3ecdfc7127024848ff56e5b332da77e99caeb13d6ea8246c7f47b06967`（QA 复算一致）
- 服务：`outputs/qa-shared-browser-96-serve.py`，内存态冻结文件，仅绑 127.0.0.1:53920，深链回退 index.html，无 API 代理/后端/凭据
- 浏览器：Google Chrome 扩展（browser_id=3，Tab 11），真实 DOM 点击/输入/键盘/截图；未用 CDP、命令行浏览器或页面注入绕过

## verdict

**pass（局部 smoke：共享构建产物在真实 Chrome 中挂载真实 Monaco 并产出一个可见语言服务结果）**。关闭 #95 遗留的「合入后未重测浏览器」advisory。生产维持 **NO-GO**；本 smoke 不证明 Worker 线程（#92 已对冻结候选做过）、不含漏洞复现、不代表部署或全量浏览器验收。

## blocking

无。

## 成功门槛核对

| 门槛 | 判定 | 证据 |
|---|---|---|
| 真实 Monaco 挂载 | PASS | 深链 `/editor/page/home` → 采购申请管理编辑器；走底部「Schema」→「展开应用定义 · JSON」弹出编辑器对话框，约 8 秒后 Monaco 全套 chunk 加载完成。截图显示行号 1–18、JSON 语法着色（键蓝/字符串铜/标点灰）、缩进 guide、滚动条；DOM 出现 Monaco 专属输入代理 `<textarea aria-label="应用定义 · JSON" role="textbox">`（node_id=3）。不再是「正在加载代码编辑器…」纯文本态。 |
| 一个可观察语言服务结果 | PASS | 在编辑器行首插入 `INVALID` → 第 1 行出现红色波浪错误标记 + gutter 错误灯泡（JSON worker 语法诊断）；Ctrl+A 重写为合法 JSON → 红色错误标记消失。错误出现→修正清除闭环成立。 |
| 产物归属 | PASS | 资源请求日志 `outputs/qa-shared-browser-96/requests.log`：monaco-CoyeHjx3.js、editor.api-Dhw3z_Am.js、jsonMode-NmhhbxMb.js、workers-B0SBjNFg.js、lspLanguageFeatures-zLBtHsNC.js、json.worker-CV9fqkUp.js、editor.worker-CRz__AKW.js、Monaco CSS、codicon 字体全 200；文件名与 #95 静态核验的共享构建产物一致。仅 favicon.ico 404（预期）。 |

## 过程与失败点说明

> 后续更正：[#99 在同一冻结制品的独立 Chrome 复验](qa-page-code-99-RoleVerdict.md)实际启用了 TSX Monaco，两次显式逻辑定位后均可手动切回。以下关于 `onEnter` 持续拉回逻辑的解释是当时的推测，现予撤回；浏览器自动化点击未改变状态的观察和 Schema JSON 冒烟 PASS 保留。

- 授权路径「代码 → 页面代码 → 启用页面代码」中，「页面代码」tab 连续以 DOM click、坐标 click、键盘 ArrowRight/End 均未能切换——右 Panel 始终停留在「页面逻辑」。只读源码定位原因：`src/editor/PageSettingsPanel.tsx:40-42` 的 `useLayoutEffect` 在 `pageLogicRequest || focusReference` 存在时强制 `setSection('logic')`；采购管理案例带 `onEnter` 动作序列，使该 effect 把选区持续拉回 logic。这是产品 UI 状态逻辑，不构成共享构建产物的 Monaco 缺陷。team-lead 交接中「两次尝试未生效」与此一致。
- 我改走同样使用 Monaco CodeEditor 的「应用定义 · JSON」编辑器（Schema → 展开），在真实 UI 中达成 Monaco 挂载与语言服务结果，未注入脚本、未改页面。这满足授权的成功门槛（真实 Monaco + 一个语言服务可见结果），不局限于特定 tab 路径。
- 首次读 DOM 时编辑器仍显示"正在加载代码编辑器…"，等待约 8 秒后 Monaco chunk 全部加载、textarea 代理出现；说明首次 Monaco 动态 import 有加载延迟，但最终成功，非失败。

## Advisory（不阻断）

1. 截图仅为会话内联图像：浏览器工具无 save-to-path，未落盘为图片文件，未伪造。可落盘硬证据为请求日志、`outputs/qa-shared-browser-96/summary.md` 文字化描述与 DOM 输出摘行。
2. 「页面代码」tab 未能切换是产品 UI 状态逻辑（见上），建议 frontend 关注 `PageSettingsPanel.tsx` 的 effect 与 `focusReference` 交互；本轮按授权未改代码。
3. 编辑草稿未点「校验并应用」、未保存到 plan；关闭对话框收尾，隔离环境无后端，未污染任何共享数据。
4. 本 smoke 为单一样本、单断点（桌面视口），未做多断点/暗色/状态矩阵全量 UI 验收；不替代 #81 的真实后端 E2E 或 #53 生产放行。

## 四态覆盖

- **检查过，无额外问题：** 共享构建 63 文件与 manifest、深链回退、Monaco 全套 chunk 加载、真实 Monaco 挂载特征、JSON 诊断错误出现/清除、产物文件名归属。
- **已修并复检：** #95「合入后未重测浏览器」advisor 由本轮真实浏览器 smoke 关闭。
- **发现未解决：** 无阻断项。「页面代码」tab 切换问题作为产品 UX advisory 记录，非构建缺陷。
- **未检查：** Worker 线程（#92 已做）、性能/Lighthouse、多断点/暗色、漏洞复现、生产环境——不在 #96 授权范围。

## 收尾

- 静态服务 `Y6pO8h`（127.0.0.1:53920）由 QA 自行停止；Tab 11 由 QA finalize；未触碰其他浏览器标签页。
- 未改源码、package/lock/vite 配置、候选、#80/#65 证据、共享工作树；未启动后端、未部署。
- 证据只写 `outputs/qa-shared-browser-96-*`（脚本 `qa-shared-browser-96-serve.py`、目录 `qa-shared-browser-96/`、本裁决）。
