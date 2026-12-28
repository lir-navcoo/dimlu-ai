# #93 新证据独立复核（QA）

**裁决：不接受作为解除 #92 通用 Editor Worker 阻断的充分证据。** 新报告扩大了观测能力，但当前可核对的只有观察器源码、诊断副本和结论文本：没有原始标题/面板的机器可读快照或可打开会话，验收主张不能在现有环境重放。唯一运行过的复现尝试返回 `status=error / LLM: timeout`，专用端口 `53911` 已关闭。因此 #92 保持 `fail`，#93 维持 completed 但只算「补录未取证」，不是通过。

## 复核结果

- 诊断副本 `outputs/qa-monaco-93-thread/diagnostic/`：冻结 manifest 的 SHA-256 仍为 `fd4fff2c1e9a1fd4a4e7c091cd7e776ada25aaaf54fd64cc7b3e09687f8216f2`。独立逐文件比较：基准 63 个文件，62 个逐字节一致；`index.html` 仅增加观察脚本引用与统一换行，另有 `selftest.html`、`worker-trace-observer.js` 及深链复制的 `editor/page/purchases/index.html` 为诊断新增。没有改 JS 产物或 Worker 文件，也没有伪造冻结 manifest。
- `worker-trace-observer.js:83–112` 只包装 `window.Worker`，调用原始 `new NativeWorker(url, options)`、透传 `postMessage`，并同时包装 `addEventListener('message', …)` 与 `onmessage` setter。冻结 `editor.api-DPJdZ7fV.js` 使用 `.onmessage = …` 接收 Worker 消息，因此这条钩子在该构建上覆盖了回复监听，不是只看到请求的一半。`worker-trace-observer.js:115–124` 记录指定的 Monaco 回退警告；`:48–70` 将判定写入 DOM 面板及 `document.title`。没有 `fetch`、外部脚本或替换 Worker 实现。设计上能够观察本轮要找的 RPC。
- `selftest.html:11` 只验证观察者能记录一次 `new Worker(...)`，这证明构造捕获可用，但不证明 `$computeLinks` 的测例语义。新报告写出的 `seq=59` 身份正确，是 RPC 序号而非调用 59 次；`type=1` 与冻结 Monaco 的 `ReplyMessage` 类型相符；同 seq 请求/回复的判定逻辑确实写在脚本里。
- **证据缺口（阻断）**：报告中的页面标题和 `TO #2 / FROM #2` 只是叙述，没有留在可核验的 DOM 文本、机器可读 JSON、`title` 值或可打开截图文件里。`outputs/qa-monaco-93-thread-verification.md:14–24` 记录前一次尝试因超时只得到 `created=0`；`qa-monaco-93-worker-thread-evidence.md` 没有明确说明新截图/DOM 的持久路径，只称「截图显示」。我在当前环境按同一 skill 用独立桌面只读打开 `53911`：GUI 任务返回 `status=error`、`error=LLM: timeout`、`step=0`，没有截图或文本；`127.0.0.1:53911` 当前 `connect_ex=10035`（无监听）。因此不能重放、不能把描述当原始证据，也不能拿观察器代码替代运行结果。
- 变量控制仍需注意：观察脚本把 `window.Worker` 换成包装函数；若它阻断了 Monaco 的真实 Worker 创建，`FALLBACK_WARNINGS=0` 与 `created=1` 的组合不支持「原样主入口下后台线程确实响应」。报告只证明包装器原样调用了 native 构造，未提供未注入入口的对照。这个风险**不是**已证实缺陷；若补齐原始面板证据并加一条未注入入口的创建/链接对照，即可消项。

## 决定

#92 RoleVerdict 不更新为 pass；`verdict: fail` 仅因证据不足，不是发现实际回退。生产保持 NO-GO。不要重开已关闭端口，不在本轮改候选/共享树、不碰 #80、不部署。若再次补录：用同一冻结文件，保存 `document.title`、观察器 `trace.events` 和面板的机器可读导出（含时间戳与 URL），并同时给未注入入口的 Worker 创建对照；QA 只按原始产物裁决。

## 补交原始产物后的复核更新（本轮，覆盖上文决定）

team-lead 补交 `outputs/qa-monaco-93-thread-raw/`：`title.txt`、`worker-trace-success.png`、`control-http.log`、`README.md`。QA 独立复核：

- `title.txt` 为 `tab_title` 原始返回，与截图面板首行逐字一致；截图 SHA-256 经 QA 复算为 `6a09a4ca18cbc265c9022f0252ba05a27eabf59833d1ddc9cdaceb46b0c0551f`，与声明一致。放大读取截图：面板首行摘要、`TO #2 {"type":0,"vsWorker":2,"req":"30","channel":"default","method":"$acceptModelChanged"…}`、编辑器第 1 行 `// http://127.0.0.1:53911/thread-probe` 呈绿色下划线链接、行号与语法着色均在。上一轮「原始产物未持久化」缺口已消除。
- `verdict()`（`worker-trace-observer.js:48–62`）逐行审阅：`COMPUTE_LINKS_REQUEST=59` 只能由 `to-worker` 且 `method="$computeLinks"` 事件产生；`REPLY_MATCH=59` 只能由其后 `from-worker` 且 `seq===request.req` 事件产生；`FALLBACK_WARNINGS=0` 只能由未捕获 Monaco 回退警告字符串产生。三者皆由运行时 MessageEvent 计算，非硬编码文本。
- 主线程同步回退 `EditorWorker(null)`（`editor/browser/services/editorWorkerService.js:295–348`）不发 postMessage、不产生 `from-worker` 事件，且必然打印 "Could not create web worker"（冻结 `editor.api-DPJdZ7fV.js` 内含该字符串）。实测 `created=1 #2`、同 seq Request/Reply、`FALLBACK_WARNINGS=0` 同时成立，与回退路径不相容。原「无法排除主线程回退」阻断被逻辑排除。
- 冻结 manifest `fd4fff2c…`、editor worker `b2b32d99…` 经 QA 复算与 #92 静态核验一致；观察器 `new NativeWorker(url, options)` 透传，不改 Monaco 调用。

**更新决定：接受补交证据，解除 #92 通用 Editor Worker 的唯一阻断，`verdict` 更新为 pass（局部验收）。** 以下为 advisory，不阻断：

1. README 版本/SHA 自述不一致：称成功运行为 v5、后续加 JSON 镜像才修改，却把当前含镜像版本（7990 字节）的 SHA `2fa7e7c7…` 标为成功运行版本。但 `verdict()` 在 6006 字节旧版与当前版逐字相同，title 含义不受影响；建议修正 README 标注，避免审计混淆。
2. 未注入入口对照未完成（README 已诚实标注）：对照页只到编辑器入口，未进入代码编辑状态。但 `FALLBACK_WARNINGS=0` + `created=1` + 同 seq 往返已逻辑排除回退，对照属加固项，建议后续补。
3. 无 `trace.events` 机器可读 JSON 镜像（重复运行未触发，未伪造）；`title.txt` 已是机器可读原始输出，足够。
4. 截图为单一样本、诊断页含观察脚本，非原样发布入口；这是 Worker 可用性的存在性证明，不是统计指标或生产放行证据。
