# Dimlu 富文本按需加载：独立验收

**加载边界通过；200 KB 首屏预算未达。** 同口径启动 JS 从 647,217 B 降至 488,661 B gzip，减少 158,556 B（24.50%）。该数字是对启动文件逐个 gzip 压缩后求和，不是生产网络传输量。

## Chrome 请求证据

本地隔离构建启用 `VITE_DIMLU_SERVER_DRAFT=1`。Chrome 访问回环静态预览，响应设置 `Cache-Control: no-store`；未连接蓝绿后端，也未发布。以下是本机日志和 UI 观察的对照（本地时间）：

| 时间 / 操作 | 独立观察 |
|---|---|
| 22:00:31–32 `/` | 应用首页渲染；6 个启动 JS 返回 200，无编辑器块请求 |
| 22:00:49 `/editor` | 示例编辑器渲染；仍为同样的 6 个启动 JS，无编辑器块请求 |
| 在示例画布放置「图文展示」 | 画布显示物料，未请求编辑器块 |
| 22:02:56 放置可编辑「富文本」 | `GET /assets/rich-text-DzckZgS-.js` 返回 200；格式工具栏与输入区可见 |

这里的浏览器只读路径是「图文展示」物料。富文本本身的 `readOnly` 分支由定向测试验证，也不导入编辑模块。

## 核算和代码验证

| 构建脚本 | gzip（B） |
|---|---:|
| `main-CxTmibal.js` | 1,422 |
| `main-1K5XeeyA.js` | 437,456 |
| `modulepreload-polyfill-P2Xu9kJm.js` | 392 |
| `react-dom-B6AC2T7v.js` | 4,094 |
| `rolldown-runtime-BWaJ3C7D.js` | 512 |
| `rich-text-view-DaFlMnQ_.js` | 44,785 |
| **启动集合** | **488,661** |
| `rich-text-DzckZgS-.js`（不计入启动集合） | 159,497 |

- 独立构建 `VITE_DIMLU_SERVER_DRAFT=1 npm run build -- --outDir outputs/prod-sim-perf/lead-final`：通过，含 TypeScript 检查。
- `python3 scripts/gates/gates.py --root . G18`：退出 0。保留富文本可访问名称，以及加载前后用于表单提交的隐藏值。
- 5 个 Vitest 文件共 76/76 通过，覆盖富文本、扩展物料、路由、已发布运行态和浏览器 fetch 回归。

加载中的安全展示和表单值有测试；模块请求失败后的提示与只读回退已实现，未做专项故障注入。此次没有测量 LCP、INP、CLS 或生产传输；调试用 sourcemap 产物不得直接作为生产发布包。

下一步优先处理首页仍立即加载的主模块（437,456 B gzip），以真实请求集验证首页与编辑器依赖拆分。本机蓝绿尚未运行；本报告不改变生产 NO-GO。
