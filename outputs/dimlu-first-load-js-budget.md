# Dimlu 首屏 JavaScript 预算复核

**结论：当前构建的启动入口尚未达到 200 KB gzip 预算。** 这不等于已经测过编辑器、Workbench 或 API 性能；生产放行仍是 NO-GO。

| 核算口径 | 结果 | 证据 |
|---|---:|---|
| 已有 Lighthouse 静态首页实际 Script 请求 | 5 条，传输 653,750 B；解压后资源 2,223,861 B | `evidence/p1/production-readiness-20261202/nonfunctional/tools/lighthouse-static-5189.json`，`network-requests`；请求 `http://127.0.0.1:5189/`，Lighthouse 13.6.0 |
| 当前 `dist/index.html` 直接声明的 JS | 1,794 B gzip | `main-C3fpueTo.js` 和 `modulepreload-polyfill-P2Xu9kJm.js` |
| 当前 `dist` 启动调用中的已识别 JS（包含前一行） | 647,213 B gzip（约 632 KiB） | `index.html`、启动模块的 Vite 依赖映射及启动时的动态 import；Python gzip，压缩等级 9，各文件独立压缩后求和 |

当前构建的 647,213 B 是已识别的启动 JS，**不是全量 dist 按大小求和**，也不是本轮浏览器对该构建的实测传输量。即使按 200 KiB 的较宽口径，也是预算的约 3.16 倍。此前 Lighthouse 使用另一份构建，两行不可混作同一次测量。

另外，开启 `VITE_DIMLU_SERVER_DRAFT=1` 的独立模拟构建 `outputs/prod-sim-build/dist` 已通过类型检查与构建。用同一算法核算，该构建已识别的启动 JS 为 **647,217 B gzip**，其中立即加载的 `main-BCAr6T8q.js` 为 640,817 B；尚未在运行中的蓝绿入口实测。

## 当前构建明细

| 文件 | gzip (B) |
|---|---:|
| `main-C3fpueTo.js`（启动入口） | 1,402 |
| `main-D666qxvF.js`（立即加载的主模块） | 640,813 |
| `modulepreload-polyfill-P2Xu9kJm.js` | 392 |
| `react-dom-B6AC2T7v.js` | 4,094 |
| `rolldown-runtime-BWaJ3C7D.js` | 512 |

主模块单独已超预算，约占已识别 gzip 体积的 99%。应先按模块归因，拆开入口不需要的编辑器、物料和运行时代码，并用冷缓存请求证明它们真正延迟加载；只改 chunk 命名或拆包而仍立即预加载，不会降低首屏成本。

## 2026-12-02：富文本按需加载独立复验（#67 / #68）

`VITE_DIMLU_SERVER_DRAFT=1 npm run build -- --outDir outputs/prod-sim-perf/lead-final` 通过类型检查与构建；5 个定向 Vitest 文件共 76/76，通过富文本、扩展物料、路由、已发布运行态与 fetch 回归。仓库版和独立版 G18 均退出 0。隐藏 HTML 字段继续参与编辑态表单提交，不进入无障碍树；可编辑区保留真实可访问名称。静态展示与 `readOnly` 不初始化编辑器，原同步注册和安全只读树重建仍保留。

| 启动 JS（按文件 gzip level 9 求和） | 数值 |
|---|---:|
| 同配置优化前 | 647,217 B |
| 优化后（Chrome 实际请求的 6 个 JS 文件） | 488,661 B |
| 减少 | 158,556 B（24.50%） |
| 仅编辑时加载的 `rich-text-DzckZgS-.js` | 159,497 B（未计入上面的启动量） |

优化后的 6 个启动文件：`main-CxTmibal.js`（1,422 B）、`main-1K5XeeyA.js`（437,456 B）、`modulepreload-polyfill-P2Xu9kJm.js`（392 B）、`react-dom-B6AC2T7v.js`（4,094 B）、`rolldown-runtime-BWaJ3C7D.js`（512 B）、`rich-text-view-DaFlMnQ_.js`（44,785 B）。静态核算使用 Python `gzip.compress(data, compresslevel=9, mtime=0)`。

真实 Chrome 与本机 `127.0.0.1:5199` 只读静态预览访问日志（`Cache-Control: no-store`）：22:00:31 首页请求上述 6 个 JS；22:00:49 `/editor` 深链仍只请求这 6 个；在隔离浏览器源的示例画布放置「图文展示」后，画布显示组件且没有编辑器块请求；22:02:56 放置可编辑「富文本」后，`GET /assets/rich-text-DzckZgS-.js` 返回 200，格式工具栏和输入区可见。`readOnly` 属性分支另由定向测试证明未导入模块；浏览器只读路径验证的是独立「图文展示」物料。试验未发布，也未连接蓝绿后端。

**结论：加载边界复验通过，200 KB 预算仍未达标。** 数值是对真实请求集合做的静态 gzip 核算，不是实际线上网络传输量。构建仍提示大块；当前最大启动成本是立即加载的主模块（437,456 B gzip）。下一轮从首页与编辑器路由的依赖边界入手，不以 chunk 改名或仍随首页预加载的拆包充数。

机器可读预算：[budget.json](prod-sim-perf/budget.json)。已分别用实施构建和独立构建复算，六个启动块、一个延迟编辑器块和预算判定一致；LCP、INP、CLS 未测，保留为 `null`。整站视觉门禁未通过全量复验，不属于本项通过范围。

## 下一次验收

- 在同一个可用的本机模拟构建中，分别记录首页、编辑器、已发布 Workbench 的首屏实际 Script 请求和 LCP/CLS/TBT；以实际启动请求核算 gzip，另报压缩和缓存条件。
- 后端列表 P95、键盘与对比度、设备兼容性分别验收。静态首页的 LCP 0.7s、CLS 0.001 和 a11y 100 不代替这些数据。
