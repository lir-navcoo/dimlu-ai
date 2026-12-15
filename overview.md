# Dimlu P1 当前交接

## 2026-12-08 接续

- [#96 共享构建 Chrome 验收](outputs/qa-shared-browser-96-RoleVerdict.md)局部通过：从「Schema → 展开应用定义 · JSON」挂载真实 Monaco，非法 JSON 显示错误，改正后消失。共享构建浏览器 smoke 已闭合；不等同于「页面代码」标签通过，也不替代 Worker 线程归属证明。
- **#98 前端调查完成。** 采购案例未选中组件时，可从右侧「页面设置」切到「页面代码」。`?panel=logic` 和同页重复显式定位能打开「页面逻辑」，用户仍可手动切回。未复现持续抢占，不改源码或测试；定向 78/78、TypeScript 通过。[#99 独立复验](outputs/qa-page-code-99-RoleVerdict.md)局部 PASS：实际启用并挂载 Monaco TSX；两次显式定位后都能手动切回。定向 70/70，类型检查、构建与生产依赖审计通过；全局门禁未通过、生产 NO-GO。#70 编辑视图全局拆分继续冻结；已确认的评分字符图标问题由 #100 单独处理。
- [#100 评分最终版本](outputs/rate-100-final-RoleVerdict.md)保留空、半、整星及原焦点和点击行为，移除首版额外的悬停和过渡；定向 49/49、类型检查、双入口构建和 Chrome 自检通过。G01 23→20，剩余为测试文件命中，原全局检查仍未过。[#101 独立复验](outputs/qa-rate-101-RoleVerdict.md)局部通过：最终夹具左右命中、半星与整星清零、Tab/Space、只读与禁用均通过；Enter 无可判定证据。独立重建 63/63 文件与冻结版字节一致；未部署，生产仍 NO-GO。
- [#102 页面代码提示核查](outputs/page-code-102-overview.md)：13px 规则落在测试显式触发的备用分支，当前生产路由未发现可达入口；相关定向 73/73。不改样式或门禁。
- [#103 本轮工程 P0 扫描](outputs/engineering-p0-103-run/result.json)：原范围、原 P0 阈值，38/38 完成、零命中、退出 0，485 个文件纳入且无读取失败。前两轮超时未复现，历史原因仍未知；#104 历史证据核对任务已完成。此结果不替代全局验收。
- #65 本机蓝绿、#81 隔离环境真实发布/导入、#97 本地隔离均已局部通过；未部署，生产 **NO-GO**。

## 生产依赖审计新增阻断

- 2026-12-04 生产依赖复扫退出 1，报告 1 高危、1 低危。锁定的 `monaco-editor@0.57.0` 引入 `dompurify@3.4.15`。旧审计仅是历史快照。#89/#90 已确认官方 Monaco 0.58.0 的依赖声明和包内副本仍为 3.4.17；#88 构建实际包含 3.4.15。单独升级或覆盖 npm 依赖都不足。用户已选隔离试点。#91 保留 Monaco 0.57.0 的隔离候选已生成，锁文件仅变 DOMPurify，生产审计自检退出 0，双入口构建及候选定向 166/166 通过。实际编辑器动态块和离线开发预打包均归因到 DOMPurify 3.5.1，四个 Worker 生成文件指纹与基线一致；尚无真实浏览器运行结论。最终验收制品为 `outputs/monaco-dompurify-91/release/`，两次构建 63 个文件逐字节相同。基线与候选全量均为 179 文件、2,472 通过、0 失败、3 待执行，退出 0；两侧首屏 JS 均为 490,474 B gzip。#92 静态核验及 Chrome 的 JS/TSX、CSS、JSON、普通 Markdown 通过，三类语言 Worker 有输出和调用链证据；通用 Editor Worker 的功能可见，但无法排除主线程回退，专项裁决未通过。[#92 独立裁决](outputs/qa-monaco-92-RoleVerdict.md)。#93 按用户选择补录线程证据：只读诊断页已验证冻结制品未被改动，但浏览器截图/点击和隔离桌面 DevTools 均超时，仍未取得线程/RPC 记录；[#93 首次尝试](outputs/qa-monaco-93-thread-verification.md)受工具超时限制；随后在外部 Chrome 扩展通道、同一冻结制品上补到 editor.worker 的线程/RPC 证据（`$computeLinks` 请求与同 seq 回复，回退警告 0），见 [#93 后续证据](outputs/qa-monaco-93-worker-thread-evidence.md)。QA 首轮复核要求机器可读原始记录；已补交原始 title、可打开截图、制品指纹和未注入入口加载日志到 `outputs/qa-monaco-93-thread-raw/`，并修正观察器 SHA 标注。QA 最终裁决 #92 为 `pass`（仅隔离试点局部验收），通用 Editor Worker 阻断解除；未注入对照未完成与单一样本仅列 advisory。用户已授权合入：#94 将四项白名单文件按隔离候选落到共享树，生产审计退出 0、六类漏洞均 0，TypeScript/双入口构建/定向 166/166/全量 2472/2475 通过，产物正向归因 3.5.1 且旧版否证。npm ci/定向首次受安全删除保护拦截，未绕过，改用非删除式安装与私有缓存完成。#95 独立复验最终 pass（局部）：公开 registry audit 复跑六类 0，锁三字段差、产物 6099 段新版映射且旧版否证，影子指纹证明其他混合改动未变。#96 早期尝试未能打开页面代码；后续 QA 从 Schema JSON 入口完成真实 Monaco smoke，详见上方最终裁决。#80 隔离栈已启动并重连保活（run ca970e0087c5，入口 127.0.0.1:23589），同源 404 与深链复验通过；#81 已由 QA 在真实 Chrome + 隔离后端完成六步 E2E 并判 pass（局部）；#97 同库双租户 404 已通过（10/10 探针）。#65 蓝绿本机模拟已实跑并保活：两槽健康全绿，switch blue→green→rollback 均 200 且 active header 匹配，受管输入未落盘；QA 独立复核 pass（局部本机模拟）；所有临时栈和容器已按标签停止，卷与证据保留，端口释放。未部署、未碰 #65/生产，生产仍 NO-GO。[#91 试点报告](outputs/monaco-dompurify-91/evidence/RoleVerdict.md)。不合入共享工作树、不部署、不重试 #80。[风险登记](evidence/p1/production-readiness-20261202/nonfunctional/tools/DEPENDENCY-AUDIT-RISK.md)。

## 运行态启动开销

- **#86 架构复核完成。** 不延迟 `ProjectStorage` 的 fallback 编译，避免改变非法 fallback 在读取存储前报错的契约。选定 #87 的窄改法：只有本地运行宿主需要计划时才查找和编译非活动本地应用。受控离线探针中，发布态这一段原先每次计算查询目录 1 次、编译并校验 2 次；发布快照自身的编译、活动应用初始化和远端 Draft 恢复都不在改动范围。不能据此得出 Chrome 性能改善。
- **#87 实现和前端自检完成。** [变更与验证记录](outputs/dimlu-runtime-plan-87.md)。`src/App.tsx` 用同一个发布 appKey 决定发布宿主和本地计划门控，不动外层 Draft hydrate。`tests/project-storage-app.test.tsx` 用同一非活动应用验证发布深链 → 本地页 → 发布深链 → 应用根页：目标目录查询累计 `0 → 1 → 1 → 1`；只在发布页经 UUID 读取 Pointer、Release 和 bundle，本地页仍显示本地内容。旧实现实际以 1 次查询触发红态；修改后转绿，相关五文件 73/73，TypeScript 和 G18 退出 0。#88 独立复验通过：有同键非活动本地稿时，模拟 Pointer 404 只显示发布错误，不回退、不读后续 Release/bundle；手动重试读到发布快照，目标目录查询始终为 0。App 整文件 13/13，TypeScript 通过。不是实际后端或 Chrome 验收。

## 应用菜单无障碍

- **#84 已实现。** `src/App.tsx` 的应用菜单可访问名称改为「可见应用标题，当前应用菜单」，与界面标题一起更新；不改可见样式、菜单或草稿／发布行为。两个测试文件维持精确定位和原业务断言，补验切换与历史导航。前端串行执行页面管理 41/41、草稿 App 11/11，TypeScript 检查退出 0；主控另跑两项名称回归和完整草稿 App 回归，通过 G18 与差异检查。[实施和验证记录](outputs/dimlu-p1-app-menu-84.md)。#85 独立复核 4/4 通过；实际 Base UI 的 jsdom 探针通过展开／收起与旧标签负对照。真实 Chrome 的可访问性树和键盘行为仍待复验；本项不改变生产裁决。

## 前一轮：后端快照与编辑器性能

- **#82 完成。** 复核了同一专用后端源码快照的 [Maven 日志](outputs/e2e80/backend-snapshot-tests.log) 和 JAR 哈希：24 项实际执行，0 失败、0 错误、0 跳过；另 1 项非回环连接测试未选中。同步确认 `PROJECT_STATE.md` 和当日工作日志。不是实际存储或浏览器验收。
- **#83 完成。** [5189 原始报告](evidence/p1/production-readiness-20261202/nonfunctional/business-page/lighthouse-editor-5189.json) / [5191 原始报告](evidence/p1/production-readiness-20261202/nonfunctional/business-page/lighthouse-editor-5191-newbuild.json) 均落在 `/editor/page/purchases`，LCP 是采购说明文字。5189 的 P1 V1 来自独立键盘走查，不能当成 Lighthouse 样本。两次模拟 LCP 为 5.532 / 4.792 秒，均超 2.5 秒；观察值为 0.729 / 0.749 秒，约 0.724 / 0.739 秒属于文本渲染等待。模拟 TBT 为 1,238 / 1,271 ms；主要长任务归到各自的主包，不能从汇总报告推断具体函数或 LCP 因果。不同构建、主机基准指数不同、各仅一次，不能报告优化收益。
- **接续条件。** 本轮未改产品代码、未启动服务。#80 专用前端仍未生成；已有的一次性测试凭据授权不变，未生成值。待具备获准的隔离构建和进程托管条件，再完成 #80/#81；性能复测固定样本并保存同轮 Chrome trace、调用栈和匹配 sourcemap。生产仍为 **NO-GO**。

## 已完成

- 修复默认浏览器 `fetch` 的 receiver 问题：`src/api/client.ts:131` 通过 `globalThis.fetch(input, init)` 调用。
- 浏览器传输与发布关联回归独立通过：5 个测试文件、26/26；TypeScript 检查退出码 0。
- 真实 Chrome 已通过「文本物料 → Enter → 页面末尾 → 确认放置」搭建空白测试页，画布可见 `P1 V1`。早期 `Illegal invocation` 的失败证据保留。
- 更新 `PROJECT_STATE.md` 和 2026-12-01 工作日志。

## 最近完成

- #38 已实现发布前服务端 Draft 保存入口。编辑器菜单可单独触发服务端保存；无身份映射时创建服务端 App 并仅绑定 Draft；已有 UUID 时执行 Draft 保存；跳过导入后通过 `retryImport` 重新 GET，404 回到导入确认、不同 schema 进入冲突，不自动写入。前端自测：相关 Vitest 38/38、TypeScript 检查退出码 0、生产构建成功。
- #41 集成回归补齐于 `tests/project-storage-app.test.tsx`：覆盖 POST /apps UUID、确认前不导入、确认后导入、最新 schema 的 PUT + If-Match、409 保留本地编辑，并断言不调用 Revision/Release/Pointer。完整文件测试 10/10 通过；`npx --no-install tsc --noEmit` 与 `npm.cmd run build` 退出码 0；QA 独立裁决 PASS，见 `evidence/p1/draft-save-app-qa-20261202/RoleVerdict.md`。

## 本轮进展

- AC-25 获准隔离演练通过，证据见 `evidence/p1/ac25-ea3f9f090078-drill/`：RPO 4.942 秒、完整 §11.1 RTO 24.258 秒；恢复 API 全流程 PASS。首轮失败 run `ac25-335db8d36b66` 的专用容器/卷保留用于审计，通过轮次容器已停止。该结果证明本地隔离恢复链路，不证明生产恢复能力。
- #33 E33–E38 双向回归夹具、E01–E32 双向自测均通过；正式工程 P0 门禁经精确扫描边界修正后完整重跑，38/38、P0=0、退出码 0，证据 `outputs/gates-engineering-p0-20261202-lead2/`。QA 独立审计复跑同样 exit 0，RoleVerdict `evidence/p1/engineering-gate-20261202/RoleVerdict.md`，确认未降阈值、未误排除业务源码。`spec_check.py` 已修复标题层级识别并补充 P1-SPEC 的归属维度、金额表示和具体事务原子性说明；S05 相关错误/告警已消除。后端/前端补证与 AC-12/23 隔离证据完成后，canonical `spec_check.py` 已稳定 exit 0：44.3 秒完成，行为证据先在 AC-12/23 补证后达到 25/26（96%），主理人签署 AC-22 对 P1 为 N/A 并回写 DoD 后达到 26/26（100%）、exit 0。P1 模式下已跳过 S09 的重复源码扫描；架构师按新哈希只读审计 PASS，确认未跳过真实测试、未降阈值、未隐藏例外口径。
- #41 本地复验 10/10 测试、tsc 和 build 退出码 0；QA 独立 RoleVerdict 已落档并通过：`evidence/p1/draft-save-app-qa-20261202/RoleVerdict.md`，范围仅限 #39/#41 组合层与存储层。

## 最终裁决与生产放行前置

- QA 最终汇总裁决：`evidence/p1/final-20261202/RoleVerdict.md`，`pass_with_exception`；主理人已签署例外，AC-22（P3 optional `compile.mode=node`）对 P1 记 N/A，已回写 `docs/specs/P1-SPEC.md` 的 AC-22 与 DoD。P1 按例外口径通过。
- §11.2 真实 Chrome 六步全部 PASS（证据 `evidence/p1/browser-112-20261202/RoleVerdict.md`）：POST /apps 201→UUID、V1 发布与 Workbench V1、仅服务端保存 V2 后刷新仍 V1、发布 V2 后显示 V2，Pointer/Release/bundle/schemaHash 交叉一致；本地未发布 App 负向用例也通过。
- 生产放行仍为 **NO-GO**，见 `evidence/p1/final-20261202/GO-NOGO.md`。该记录中的「AC-22 未回写」是采集时快照；现行 Spec 已明确 P1 N/A，规格门禁复跑通过。这不是功能实现证据，也不改变放行结论。AC-25 本地隔离演练 PASS 不等于生产恢复能力证明。
- 本机蓝绿模拟：修正了槽位启动、数据库初始化、租户 UUID、同源 API 与 SPA 深链回退。`test_prodsim.py` 的 7 项 stub/mock 回归全部通过；blue/green 两槽及 edge 的真实只读预检均退出 0。独立构建 `outputs/prod-sim-build/dist` 开启服务端 Draft，未覆盖现有 `dist` 或 QA 产物。用户选择本机安全注入，当前可见 0/4；本轮未创建模拟容器、网络或卷，未运行真实槽位、切流或回滚。
- 首屏预算复核见 [Dimlu 首屏 JavaScript 预算复核](outputs/dimlu-first-load-js-budget.md)：富文本编辑器拆为按需块，首页启动 JS 在同口径下由 647,217 B 降至 488,661 B gzip（−24.50%），仍高于 200 KB。真实 Chrome 与本机访问日志确认：首页、编辑器深链和画布「图文展示」不请求编辑器块；放置可编辑「富文本」才请求，工具栏可见。TypeScript、独立构建、G18 与 76 项定向回归均通过；`readOnly` 分支由定向测试覆盖。机器可读的 [预算明细](outputs/prod-sim-perf/budget.json) 已用两份独立构建复算一致；LCP、INP、CLS 尚未测量。该结果不替代业务页性能、HTTP 隔离、P95、键盘和兼容矩阵实测。
- #70 编辑视图拆分仅保留候选：构建和类型检查通过，按 manifest 核算首屏为 355,274 B gzip（比当前基线少 27.3%，仍超 200 KB），没有 Chrome 实测。候选定向回归从 193/193 降至 166/193，未合入。共享工作树恢复后独立重建，入口 HTML 与六个启动脚本和基线逐字节一致，草稿 App 集成回归 11/11 通过。随后在隔离副本仅适配三个文件的首次视图等待，定向复跑 193/193。全量同集对照（179 文件、2,473 项）发现候选 134 项失败，对照基线 12 项；12 项共同、122 项候选独有（29 文件），所以暂停路由级拆分，不再扩大测试迁移。Chrome 候选验收未启动，355,274 B 不作交付结果。
- #72 只读归因完成：仅 `src/editor/DataPanel.tsx` 的数据源表单值得考虑单点试验，归因 13,107 B 未压缩生成代码；不是 gzip 节省量。用户已选择保持首开同步，不做隔离试点。未改产品源码、既有测试或发布流程。[#73 独立复核](outputs/qa-shared-baseline-73/RoleVerdict.md)已完成：原 12 项超时中 11 项通过分文件复跑；`tests/form-panel.test.tsx:136` 分文件 17.682 秒、单用例 17.864 秒，均触发原 15 秒阈值，无业务断言报错。全量不能判为通过。
- [#74 CPU 采样](outputs/qa-form-timeout-74/RoleVerdict.md)：标签和角色查询占用例回调采样的 62.69%，React 同步渲染占 26.67%。采样运行仍超时，未改产品或测试。#75 只改 `tests/form-panel.test.tsx`，将弹窗控件查询限于具名弹窗，保留原交互、全局断言和 15 秒门限。单例两次通过（14.464 / 14.577 秒），整文件 4/4（目标 13.518 秒）；[#75 独占全量](outputs/qa-form-scope-75/RoleVerdict.md)已完成：179 文件、2,473 项，2,467 通过／3 超时／3 跳过，退出 1；目标在全量中仍为 17.955 秒，且未发现新增失败。保留未提交的测试限域补丁，不视为全量修复，也不把历史 12→3 单独归因于补丁。
- [#76 负载归因](outputs/qa-timeout-load-76/RoleVerdict.md)：单 worker 全量 2,469/1/3，3 项超时中 2 项转绿（并发负载贡献），仅 `form-panel.test.tsx:136` 仍 15.140s（超阈值 0.140s、无断言失败），判为资源敏感阈值边缘用例而非产品缺陷。诊断非验收；QA 建议停止叠加测试补丁。
- [#77 生产前置 2/3 实测](evidence/p1/production-readiness-20261202/nonfunctional/business-page/RoleVerdict.md)：编辑器业务页 CLS 0.001 达标、**LCP 5.5s 不达标**、TBT 1240ms；键盘 Tab/Enter/Esc 与焦点环 PASS，但 `.viewport-width` 对比度 3.53:1 < 4.5:1 不达标——已由前端修 `#5b6779` 并经独立复测 PASS（新构建 bundle 新色命中/旧色归零，Lighthouse color-contrast score 1、0 FAIL、a11y 1.0，证据 `business-page/contrast-fix-recheck-RoleVerdict-newbuild.md`）。列表 P95 与已发布 Workbench 因无后端 BLOCKED、未编指标；兼容无真机声明不支持。前置 2/3 未满足 GO，生产 NO-GO 不变。checkpoint 无回退复核为「未变差」但工具因平台期返回非 0（非回退），底层 gates.py 未全绿。
- [#80 单槽隔离验收预检](evidence/p1/E2E80-RoleVerdict.md)：Docker 与三种依赖镜像可用，候选回环端口在预检时空闲；预检时专用输入 0/4、制品未核验。用户随后明确授权为 #80 生成一次性测试凭据，JAR 已离线打包；#82 后续在同一独立后端快照执行 24 项离线定向测试，全部通过。1 项连接非回环地址的 PostgreSQL 超时测试未选中，未修改代码或配置，JAR 哈希不变。原始输出见 [后端快照测试日志](outputs/e2e80/backend-snapshot-tests.log)。隔离前端构建被执行策略阻止，未生成专用前端产物。未生成凭据、未创建或启动服务。授权不含蓝绿或生产。#81 等待获准的隔离执行环境；P1 无服务端列表接口，不能用应用详情或模拟请求替代列表 P95。生产 NO-GO 不变。
