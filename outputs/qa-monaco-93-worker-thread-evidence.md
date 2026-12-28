# #93 后续：通用 Editor Worker 线程证据已补录

**结论：在专用诊断页中，冻结的 editor worker 线程确实收到 `$computeLinks` 请求并返回同序号回复；未见主线程回退警告。** 这是 #92 唯一缺口的行为证据，仍由 QA 做最终裁决。

## 方法

- 使用 `outputs/qa-monaco-93-thread/diagnostic/`。除入口 HTML 注入 Worker 观察脚本外，其余冻结产物逐字节一致；冻结 manifest SHA-256 仍为 `fd4fff2c1e9a1fd4a4e7c091cd7e776ada25aaaf54fd64cc7b3e09687f8216f2`。
- 观察脚本包装 `window.Worker`，记录 Worker 创建、发往 Worker 的消息及来自 Worker 的回复，并把判定摘要写入页面标题。它匹配 `$computeLinks` 请求和同 `seq` 的回复，同时记录 Monaco 的“Could not create web worker”主线程回退警告。
- 先以 `selftest.html` 验证观察器：直接 `new Worker('/assets/editor.worker-CRz__AKW.js')` 后，标题立即显示 `created=1`，证明包装器能捕获实际 Worker 构造。
- 再用外部 Chrome 扩展通道打开同一冻结诊断页的编辑器深链。页面代码已启用，在页面 React 代码顶部输入良性注释 `// http://127.0.0.1:53911/thread-probe`，触发通用链接识别。

## 实测结果

页面标题最终稳定为：

```text
EDITOR_WORKER created=1 #2 /assets/editor.worker-CRz__AKW.js | COMPUTE_LINKS_REQUEST=59 | REPLY_MATCH=59 | FALLBACK_WARNINGS=0
```

- `created=1 #2`：诊断页观察到由应用触发创建一个 worker，URL 为冻结产物 `assets/editor.worker-CRz__AKW.js`，其 SHA-256 与 #92 静态核验一致。
- `COMPUTE_LINKS_REQUEST=59` 和 `REPLY_MATCH=59` 中的 `59` 是 Monaco RPC 的 `seq`，不是 59 次请求；观察器找到 `method="$computeLinks"` 的主线程请求及同一 `seq` 的 worker 回复。
- `FALLBACK_WARNINGS=0`：未观察到 Monaco 打印主线程回退警告。
- 截图显示 URL 在编辑器中被识别为链接，观察面板同时列出 `TO #2` 请求与 `FROM #2` 回复（回复 `type=1`、`seq=59`）。

## 边界

- 诊断页为冻结制品加只读观察脚本，不是生产发布入口；观察脚本不替换 Worker、不改 Monaco 调用、不加载外部脚本。
- 这是行为级 RPC 证据，不虚构 DevTools 内部抓包；没有漏洞复现、攻击载荷、后端、真实业务数据、#80 或生产操作。
- 最终关闭 #92 与否由 QA 据此裁决。
