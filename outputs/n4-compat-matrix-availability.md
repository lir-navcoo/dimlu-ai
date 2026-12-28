# N4 — 兼容矩阵 A/B/C 设备/环境可用性确认

- 角色：QA 测试工程师（严过关 / mvp-dev-expert-team-qa）
- 日期：2026-12-12
- 范围：**仅设备/环境可用性盘点**，不验收、不模拟冒充真机通过；只读核实，不改代码/门禁/阈值/契约，不安装新软件，不碰生产，不 git 提交
- 证据性质：本机实际只读命令 + 权威文档原文引用；A/B/C 定义来源全部标注文件与行号

---

## 结论摘要（先看这里）

1. **A/B/C 在契约里从未被精确定义。** `P1-SPEC.md` 无浏览器兼容矩阵档位，`package.json` 无 `browserslist`、无 `.browserslistrc`。多份权威文档明写「A/B/C 三档未在 Spec 锁定」，没有给出「A=某浏览器某版本、B=某设备、C=某设备」的映射。文档中唯一反复出现的具体环境类别是：**Chrome（本机可用）/ iOS Safari / 微信 X5 / 低端安卓**。因此本任务**不自行编造 A/B/C 到设备的对应关系**，改按这些「被点名的具体环境类别」逐项判定，并明确字母映射缺失这一事实。
2. **本机只有桌面 Chromium 系环境可用**：Chrome 158.0.8127.108、Edge 159.0.4402.55（均已验证可执行文件可运行）；内置 WorkBuddy Browser（桌面 CEF/Chromium）。
3. **三个真机专属类别全部 BLOCKED**：iOS Safari（无 iPhone/iPad、无 WebKit 引擎）、微信 X5（无安卓微信/X5 WebView、无 adb/模拟器）、低端安卓（无安卓设备、无 Android SDK）。
4. **模拟环境不等于真机**：桌面 Chrome / HeadlessChrome / 内置 CEF 浏览器均**不能**代表 iOS Safari、微信 X5 或低端安卓；不把任何模拟/桌面结果写成这三类真机兼容通过。

---

## 一、A/B/C 矩阵定义来源（查清：到底要求什么环境）

### 1.1 权威文档原文（均未锁定精确版本/设备）

| 来源 | 原文 | 说明 |
|---|---|---|
| `evidence/p1/final-20261202/GO-NOGO.md:36` | 「浏览器兼容 A/B/C 三档**未在 Spec 锁定**、无 browserslist、无 iOS Safari/微信 X5/低端安卓真机」 | 明确 A/B/C 未锁定 |
| `evidence/p1/final-20261202/GO-NOGO.md:51` | 「兼容 A/B/C 三档**锁定**并有真机证据或明确不支持声明」（GO 前置条件） | 要求「锁定 + 真机证据或不支持声明」 |
| `.../nonfunctional/business-page/RoleVerdict.md:50-51` | 「### 浏览器兼容 A/B/C — Spec **未锁定 A/B/C 三档具体机型/版本**；本机仅 Chrome/HeadlessChrome 可用，iOS Safari、微信 X5、低端安卓**无真机**，明确声明不支持/未验证」 | 明确无具体机型/版本 |
| `.../nonfunctional/business-page/RoleVerdict.md:70` | 「锁定浏览器兼容 A/B/C 档位；无真机则接受"不支持声明"作为该档结论」 | 给(dev)出的合法结论口径 |
| `.../nonfunctional/ADDENDUM-20261202.md:30` | 「Spec 未锁 A/B/C 档、无 browserslist、G19 exit 1（15 处）、本机仅 Chrome；iOS Safari/微信 X5/低端安卓未真机」 | 再次确认 |
| `.../production-readiness-20261202/RoleVerdict.md:39` | 「浏览器兼容矩阵 A/B/C 三档在 Spec 未锁定，本机仅 Chrome 扩展可用（iOS Safari/微信 X5/低端安卓未真机验证）」 | 再次确认 |
| `docs/specs/P1-SPEC.md`（全文检索） | 无 A/B/C 兼容矩阵章节；仅 §7.1 的 RustFS「S3 探测矩阵」、§8「迁移与兼容」与浏览器兼容档位无关 | Spec 未定义 A/B/C |
| `package.json` / `.browserslistrc` | 均无 `browserslist` 配置 | 无目标浏览器声明 |
| `scripts/gates/gates.py:480-507`（G19） | 以静态规则检查 iOS/微信/WebView 白屏风险写法：`100vh`、`playsinline`、`:has()` 无 `@supports`、`backdrop-filter` 缺 `-webkit-`、`::-webkit-scrollbar` 缺 `scrollbar-width`、`sticky`+`overflow:hidden` | 只有「风险静态检查」，不是矩阵定义，也不是真机证据 |

### 1.2 定义查清结论

- **A/B/C 字母 ↔ 具体浏览器/版本/设备的映射：不存在于任何契约或证据文档。** 无法从素材还原「A=谁、B=谁、C=谁」，任何字母映射都会是杜撰。
- **反复被点名、可据以判定的具体环境类别只有四个**：桌面 Chrome（可用）、iOS Safari、微信 X5、低端安卓（后三者为真机专属、此前声明不支持）。
- 因此下面第二节按这**四个具名类别**逐一给可执行结论；对 A/B/C 字母的结论是：**只要 A/B/C 中任一档映射到 iOS Safari / 微信 X5 / 低端安卓，该档即 BLOCKED**；若某档映射到桌面 Chrome，则该档可实测。字母本身待主理人在 Spec 锁定。

---

## 二、本机环境实测盘点（只读命令，实测值）

### 2.1 操作系统

| 项 | 实测值 |
|---|---|
| OS | Microsoft Windows 11 专业版，build 26300，64 位 |

### 2.2 已安装浏览器（注册表/文件系统 + 可执行文件版本核对）

| 浏览器 | 是否安装 | 版本 | 路径 / 核验方式 |
|---|:---:|---|---|
| Google Chrome | ✅ | **158.0.8127.108** | `C:\Program Files\Google\Chrome\Application\chrome.exe`；`chrome.exe --version` 实测输出 `Google Chrome 158.0.8127.108` |
| Microsoft Edge | ✅ | **159.0.4402.55** | `C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe`；文件 VersionInfo 实测 |
| Mozilla Firefox | ❌ | — | 常见安装路径不存在 |
| QQ 浏览器 | ❌ | — | 常见安装路径不存在 |
| Brave / Opera | ❌ | — | 常见安装路径不存在 |

### 2.3 浏览器自动化/测试通道

| 通道 | 可用性 | 细节 |
|---|:---:|---|
| 真实 Chrome 可执行文件 | ✅ | 版本见上；Lighthouse 13.6.0 已用 `CHROME_PATH` 指向本机 Chrome（HeadlessChrome 158）产出过业务页证据 |
| 内置 WorkBuddy Browser | ✅ | `browsers_list`：`browser_id=1`，name=WorkBuddy Browser，type=desktop，protocol 1.2，capabilities=navigation/screenshot/cua/batch/dom_cua/visibility；**桌面 CEF/Chromium 系，不是真机移动浏览器** |
| 外部 Chrome 扩展通道 | ⚠️ 本次会话未连接 | #93 曾用外部 Chrome 扩展通道；本次 `browsers_list` 仅返回 1 个内置桌面实例，无独立扩展浏览器实例 |
| axe-core / Lighthouse | ✅ | `package.json` 固定 `axe-core@4.10.3`、`lighthouse@13.6.0`（历史证据已用） |
| Playwright（含 WebKit/Firefox 引擎） | ❌ | 无 `ms-playwright` 缓存，package.json 无 playwright 依赖 → **无 WebKit 引擎，无法替代 iOS Safari** |
| Puppeteer | ⚠️ 仅 `puppeteer-core` | 无自带浏览器缓存（`~/.cache/puppeteer` 不存在），须依赖本机 Chrome，同样只是 Chromium 桌面 |
| Node / npm | ✅ | Node v22.23.4 / npm 10.9.9 |

### 2.4 真机 / 模拟器（关键 BLOCKED 依据）

| 项 | 实测 | 结论 |
|---|---|---|
| `adb` | `Get-Command adb` 未找到 | 无安卓调试桥 |
| `emulator`（Android SDK） | 未找到；`ANDROID_HOME` / `ANDROID_SDK_ROOT` 均为空 | 无安卓模拟器 |
| `xcrun`（iOS Simulator） | 未找到 | Windows 无 iOS 模拟器（iOS Simulator 仅 macOS/Xcode） |
| 微信桌面版 | 常见路径不存在 | 无微信客户端；且桌面微信 ≠ 安卓微信 X5 WebView |
| computer-use 独立桌面 | 唯一可操作目标 `child_session`，state=not_created | 是一台隔离的 Windows 桌面，**不是移动真机，也不是移动模拟器** |

---

## 三、逐项可执行判定

> 判定口径：能实测 = 本机有目标环境且此前已有真机/真实浏览器证据路径；部分能 = 本机有同类引擎但非目标设备/版本；BLOCKED = 缺目标真机或引擎，且模拟不等于真机。

| 具名环境类别 | 判定 | 依据 | 缺什么 / 备注 |
|---|:---:|---|---|
| 桌面 Chrome（158.0.8127.108） | **能实测** | Chrome 可执行文件实测可运行；历史 #77 已用真实 Chrome + Lighthouse HeadlessChrome 158 产出键盘/Lighthouse 证据 | 无；这是本机唯一可给实测证据的类别 |
| 桌面 Edge（159.0.4402.55） | **能实测（桌面 Chromium）** | Edge 实测安装 | 若 A/B/C 某档要求 Edge 特定版本，需先锁定版本号；当前仅确认已装 |
| iOS Safari | **BLOCKED（真机专属）** | 无 iPhone/iPad；无 WebKit 引擎（无 Playwright WebKit）；`xcrun` 缺失，Windows 无法运行 iOS Simulator | 需：iPhone/iPad 真机 + Safari，或 macOS+Xcode iOS Simulator（并锁定 iOS/Safari 版本） |
| 微信 X5（安卓微信内置 WebView） | **BLOCKED（真机专属）** | 无安卓微信 X5；无 `adb`、无 Android SDK/模拟器；桌面微信 ≠ X5 | 需：安装微信的安卓真机（含 X5 内核）或可跑 X5 的安卓模拟器 + adb，并锁定微信/X5 版本 |
| 低端安卓 | **BLOCKED（真机专属）** | 无安卓设备；`adb`/`emulator`/Android SDK 均缺失 | 需：低端安卓真机（具体机型/安卓版本待锁定）+ adb，或使用配置明确的安卓模拟器（不等同真机，需单独声明） |

### 3.1 对 A/B/C 字母的结论（在字母映射未锁定前）

- **无法给出「A 能测 / B 不能测 / C 不能测」的字母级判定**，因为契约从未定义字母对应哪个环境——这是本次盘点最重要的发现，不是遗漏。
- 可确定的执行规则：
  - 若 A/B/C 中某档 = **桌面 Chrome/Edge** → 该档**能实测**（证据路径已在）。
  - 若某档 = **iOS Safari / 微信 X5 / 低端安卓** → 该档**BLOCKED**，合法结论是既有的「明确不支持/未验证声明」（`business-page/RoleVerdict.md:64,70`、GO-NOGO.md:51 均认可此口径）。
- 桌面 Chrome / HeadlessChrome / 内置 CEF **不得**用来冒充上述三类真机兼容通过。

---

## 四、解除 BLOCKED 所需条件（按类别）

| 类别 | 所需条件 | 是否需用户/领队决策 |
|---|---|---|
| 锁定 A/B/C 定义 | 在 `P1-SPEC.md` 明确每档对应的浏览器/版本/设备（如 A=桌面 Chrome 158 / B=iOS Safari 某版本 iPhone / C=微信 X5 某版本低端安卓），并补 `browserslist` | **是**——这是产品/契约取舍，须由主理人/用户定，QA 不代定 |
| iOS Safari | iOS 真机（iPhone/iPad，锁定 iOS 与 Safari 版本）；或 macOS+Xcode iOS Simulator | 是——涉及设备/环境投入 |
| 微信 X5 | 装微信的安卓真机（锁定微信/X5 版本）；或可运行 X5 的安卓模拟器 + adb | 是——涉及设备/环境投入 |
| 低端安卓 | 指定低端机型真机（锁定安卓版本）+ adb | 是——涉及设备/环境投入 |
| 若接受「不支持声明」 | 主理人按 `GO-NOGO.md:51` / `RoleVerdict.md:70` 口径签署该档不支持/未验证，作为该档结论 | 是——签署决策 |

---

## 五、纪律自检

| 约束 | 遵守情况 |
|---|---|
| 不改代码/门禁/阈值/契约 | ✅ 未改，仅新建本证据文件 |
| 不 git 提交 | ✅ 未提交 |
| 不碰生产 / 不安装新软件 | ✅ 全程只读命令 |
| 模拟不冒充真机 | ✅ 桌面 Chrome/CEF 明确标为非真机，三类真机全部 BLOCKED |
| 不自行编造 A/B/C 定义 | ✅ 明确报告字母映射缺失，按具名类别判定 |
| 需要决策的事交主理人 | ✅ 第四节列出必须由主理人/用户锁定的事项；未代定 |

## 六、覆盖四态

- **检查过无额外问题：** 本机浏览器清单与版本、自动化通道、真机/模拟器缺失状态均已只读核实。
- **已修并复检：** 无（本任务为盘点，不涉及修复）。
- **发现未解决：** A/B/C 契约未锁定；iOS Safari / 微信 X5 / 低端安卓三类真机环境缺失（BLOCKED）。
- **未检查：** 未在 iOS Safari / 微信 X5 / 低端安卓上执行任何功能或兼容性实测——原因是本机无对应真机/引擎，无法检查；也未做任何模拟冒充。
