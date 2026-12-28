# #100 评分 SVG 修复 — RoleVerdict

- **verdict:** pass（本任务的评分图标、既有交互和定向回归；不是全局门禁通过或生产放行）。
- **blocking:** 无本任务范围内未解决的阻断。
- **advisory:** 全局 G01 仍 FAIL 20，全部位于 `tests/`；G08 采用与项目 Spec 冲突的 RemixIcon 默认白名单；详见下面原始门禁和既有裁决。本轮只使用项目锁定的 `lucide-react`，未改门禁配置或测试数据。保留现有 26×30 / 13×30 命中区域，不宣称达到通用 44px 触控目标。

## 改动和边界

| 文件 | 改前 raw Git blob | 改后 raw Git blob | 变更 |
|---|---|---|---|
| `src/materials/rate.tsx` | `5d278f7ead691f8a1311f94b141791c10c1f7943` | `7f77b2796a29cad237274cccbd7f3a82c91de4c9` | 每颗星一个 `aria-hidden`、不接收指针的 SVG 视觉层；轮廓与填充均用 Lucide `Star`。原生按钮先半后整，名称、按压、禁用/只读、回调不变。 |
| `src/materials/materials.css` | `41fa53ebe21287eb6be77ac2132a1bd0111779fb` | `060cd6cfddd973de718ab0b4aa6579fcd08a5891` | 限评分段。半星填充左裁剪、右保留轮廓，不生成 SVG id；现有琥珀色收为评分局部 token，轮廓复用 `--material-text`。保留焦点样式；悬停/按压复用现有强调色，100ms opacity，降级禁用过渡。 |
| `tests/extended-components.test.tsx` | `041d40d32d4ab277f4041a268b1d78e2270e45f9` | `e15fab10b2a4632549099b0f4d69b0e06c077ca7` | 限评分组：SVG 空/半/整、按压状态、击中顺序、半星/整星清零、只读与禁用。原有 rich text 4 增 4 删全部保留。 |

没有新增依赖、schema/API/联动、全局换色、门禁调整、后端、提交或发布；既有 #94/#99 文件未覆盖。

## 验证命令与退出码

环境：Node 22.22.2、npm 10.9.7、Vitest 5.1.1、Vite 8.3.6、Python 3.13.14。`$PKG` 为专家包 2.3.4 的根目录。

| 验证 | 命令 / 结果 | 证据 |
|---|---|---|
| 定向改前/改后 | `node node_modules/vitest/vitest.mjs run tests/extended-components.test.tsx --fsModuleCachePath=outputs/rate-100-{baseline-cache,vitest-cache} --reporter=default`，分别使用上述单一路径；47/47 → 49/49，各 exit 0，原有 act 警告仍在 | `rate-100-baseline-test.log`、`rate-100-test.log` |
| 类型 | `node node_modules/typescript/bin/tsc --noEmit`，exit 0，无诊断 | `rate-100-tsc.log` |
| 双入口改前/改后 | `node node_modules/vite/bin/vite.js build --outDir outputs/rate-100-<baseline-build 或 build> --manifest --sourcemap`，均 exit 0，各 63 文件。生产产物 JS sourcemap 指向改后 `rate.tsx`，两个入口 CSS 均包含 `.material-rate-visual` | `rate-100-baseline-build.log`、`rate-100-build.log`、`rate-100-build/.vite/manifest.json` |
| G01 全局 | `PYTHONIOENCODING=utf-8 python3 "$PKG/scripts/gates/gates.py" emoji --root D:/Projects/dimlu-ai`，均扫 426 文件，FAIL 23 → FAIL 20，均 exit 1；改后同配置 `--json` 显示 20/20 都在 `tests/`，没有评分产品命中 | `rate-100-g01-before.log`、`rate-100-g01-after.log`、`rate-100-g01-after.json` |
| 附加原始门禁 | `python3 "$PKG/scripts/gates/gates.py" color filesize fontsize radius icons motion --root D:/Projects/dimlu-ai`，exit 1：G02 584、G03 118、G06 3、G07 72、G08 46，G16 PASS。G08 JSON 明列 `src/materials/rate.tsx:1`：规则只许 RemixIcon；P1 Spec §0.2/AC-24 和既有 `evidence/p1/gate-adjudication.md` 明确锁 Lucide（不构成混用） | `rate-100-other-gates.log`、`rate-100-g08-after.json` |
| 补充全局静态视觉 | 对工作区依次运行专家包 `visual_align_check.py`、`layout_variety_check.py`、`craft_baseline_check.py`、`visual_metrics_check.py`、`design_drift_check.py`。日志分别为对齐 FAIL 40,717（包含 outputs 产物）、版式 PASS、工艺 FAIL 1,658、静态度量 1,569 / P0 319（10 条 DOM 项未运行）、漂移 5 / P0 1；这些是非定向扫描，不用来替代评分浏览器实测 | `rate-100-*check.log` |

#100 首屏启动闭包（入口及直接动态入口的静态依赖，gzip level 9，不是 Web Vitals）：首页 490,474 → 490,507 B（+33 B），`canvas-runtime` 538 → 536 B。未测 LCP / INP / CLS。

## 失效模式自检

| 风险 | 核验 |
|---|---|
| 只覆盖成功路径 | 补了只读、禁用、半星与整星清零；保留既有数值夹取及同文件断言。 |
| 静默逻辑错误 | DOM 断言覆盖 SVG 层、填充、`aria-pressed` 和按钮顺序；真实浏览器复核了坐标命中、焦点与更新后的成绩。 |
| 幻觉依赖或接口 | 使用清单与 `MaterialIcon.tsx` 中已有的 `lucide-react` `Star`；无新依赖、新 API。 |
| 缺失系统上下文 | 改动只在表现层；本任务无后端、权限、配额或租户调整，未声称覆盖这些系统行为。 |
| 性能盲点 | 无新 IO；每组仍最多十颗，SVG 随定长评分控件渲染；构建预算差值已记录。 |
| 静默漏导入或失败 | `tsc`、双入口构建和 Chrome 均通过；无新增异步分支。 |

## 浏览器证据与独立复验

Chrome 官方扩展在直接使用真实 `RateMaterial` 与两份生产物料 CSS 的合成夹具上验收（无注入、无 API、不读写真实数据）。改前录得 `0/3`、`1.5/3`、`2/3` 样本，固定 `1.5/3` 的第二颗几乎显示整颗填色；改后三者轮廓/左半填充/整形填充清晰可辨。实际点击第二颗左半 `x=42,y=126` → `1.5/3`，右半 `x=56,y=126` → `2/3`，重复右半 → `0/3`。随后 `Tab` 显示第三颗左半的焦点环，`Space` 后 → `2.5/3`。点击只读行和禁用行成绩不变。默认色复算：轮廓对白底 10.355:1、轮廓对填色 4.821:1、成绩对白底 4.759:1；辨别不只依赖颜色（实心覆盖面积和数字成绩）。未验真实手机、暗色主题或 390/768/1440 的工作台多断点；截图裁剪宽度不算视口宽度。图像见 #100 会话内联，HTTP 记录 `rate-100-serve-{before,after}.log`。

- 项目构建：`outputs/rate-100-build/`，manifest SHA-256 `070132c2638948e71e52560ddd47feef02f5473f5d536abf80b57861d65c9fae`。
- 合成夹具：`outputs/rate-100-fixture/`，冻结改前 `outputs/rate-100-visual-before/`，改后 `outputs/rate-100-visual-after/`。从工作区执行 `node outputs/rate-100-serve.mjs before 53926` 或 `node outputs/rate-100-serve.mjs after 53927`；先查端口空闲，再用官方 Chrome 打开对应 `http://127.0.0.1:<端口>/`。脚本只读冻结 HTML/JS/CSS，仅处理 GET/HEAD，且仅绑定回环。
- 本轮独立端口 53926/53927 均已停止，复查 `ECONNREFUSED`；Chrome 测试标签已 finalize。
