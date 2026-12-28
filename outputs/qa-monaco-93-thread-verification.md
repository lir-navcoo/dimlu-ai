# #93：通用 Editor Worker 线程证据补录尝试

**后续更新：首次尝试受工具超时限制；随后用外部 Chrome 扩展通道和同一冻结制品取得线程/RPC 证据，详见 [qa-monaco-93-worker-thread-evidence.md](qa-monaco-93-worker-thread-evidence.md)。**

**结果：按用户选择执行了补录尝试，但未取得新的线程/RPC 证据。#92 的 fail 裁决不变，生产仍为 NO-GO。**

## 已执行

- 保留冻结候选 `outputs/monaco-dompurify-91/release/` 不变，manifest SHA-256 仍为 `fd4fff2c1e9a1fd4a4e7c091cd7e776ada25aaaf54fd64cc7b3e09687f8216f2`。
- 新建仅供诊断的 `outputs/qa-monaco-93-thread/diagnostic/`：复制冻结制品 63 个文件，除 `index.html` 注入一段观察脚本外，其余 62 个文件 SHA-256 与冻结产物逐字节一致。诊断副本不是候选、不是交付制品。
- 观察脚本只包装 `Worker`，记录 Worker 创建、发往 Worker 的消息和来自 Worker 的回复，并把判定摘要写入页面标题：`EDITOR_WORKER created=... | COMPUTE_LINKS_REQUEST=... | REPLY_MATCH=... | FALLBACK_WARNINGS=...`。它匹配 `$computeLinks` 请求和同 `seq` 回复，也记录 Monaco 的主线程回退警告。
- 专用静态服务仅绑定 `127.0.0.1:53911`，未连接后端、未使用共享数据、未部署。

## 实测与限制

- 诊断页标题在可读取时一直显示 `EDITOR_WORKER created=0 | COMPUTE_LINKS_REQUEST=none | REPLY_MATCH=none | FALLBACK_WARNINGS=0`。未能把页面推进到能够由观察脚本捕获 editor worker 与 `$computeLinks` 的状态。
- 浏览器截图和部分 DOM 点击多次返回 `provider invocation timed out` / `CDP Input.dispatchMouseEvent timed out`，因此无法可靠定位并点击「展开页面 React 代码」。
- 尝试用隔离桌面 GUI 代理打开 Chrome DevTools、查看 Sources → Threads 并核对 worker 响应，任务返回 `status=error`、`error=LLM: timeout`，没有可用截图或线程记录。
- 因此本轮既没有拿到新的 Worker 线程证据，也没有发现新的产品回归。不能把专用脚本存在、页面标题可读或 HTTP 静态资源请求当作线程响应。

## 收尾

- 诊断标签页已 finalize，专用端口 53911 已确认释放；冻结候选未修改，共享依赖、#80、后端和生产均未触碰。
- 若要继续补齐，只能改用确实能观察该专用标签 Worker 线程或消息的环境，并使用同一冻结制品和良性编辑操作；不能降低 #92 门槛或把 #93 的尝试记为通过。
