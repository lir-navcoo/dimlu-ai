# Dimlu 路由规划（appId 前置 + mode 中间参数）

- 状态：待主理人评审
- 日期：2026-11-29
- 作者：首席架构师 高见远
- 前置决策：ADR-0002（Java 控制面 + Node 编译门禁 + 浏览器 CSR + 微前端只做路由级边界）
- 本文重写于 2026-11-29，取代上一版「固定前缀边界」方案（`/editor/*` + `/apps/*`）
- 本文只做路由规划，不改动任何源码文件

---

## 0. 结论速览

1. **canonical 形式：`/:appId/:mode/:pageId`**。appId 是根命名空间，mode 是中间控制参数，pageId 在 app 内唯一。
2. **pageId 可跨 app 重复**：应用创建副本后，副本里的 `home`、`purchases` 等 pageId 与原应用同名，不会冲突。appId 承担全局隔离。
3. **mode 枚举（四种）**：`editor`（设计态）、`workbench`（运行时工作台）、`preview`（运行时草稿预览）、`admin`（应用管理）。
4. **不设 `run`**：已发布 Pointer 的运行由 `workbench` 承担；`preview` 只做页面级草稿预览。
5. **保留字必须禁止作为 appId**：`admin` / `apps` / `login` / `auth` / `forbidden` / `not-found` 等平台级路径段不可用作应用 ID，否则 `/admin` 会产生歧义。
6. **根 `/:appId` 只标识应用，不跳转到设计态**：它是运行时命名空间根；正式运行态用 `workbench`，设计态用 `editor`，两者都显式带 mode。
7. **预览只有页面级**：删除 `/:appId/preview`（应用级预览），只保留 `/:appId/preview/:pageId`。
8. **平台管理 `/admin/*` 与应用管理 `/:appId/admin/*` 并存**：前者是平台租户/用户/审计，后者是单应用的设置/流程/规则/发布。
9. **不做旧链接兼容**：本文是全新规划，源码尚未落地，不设重定向层与迁移期。

---

## 1. 现状核心缺陷

根因仍是 **appId 不在编辑器路径**：`editorRoutePath(pageId, panel)` 不接收 appId，工作上下文由 `history.state.dimluApplicationKey` + `activeAppId` + `dimlu.workbench.applications.v1` 三处隐式拼出。由此派生：

- 深链不可分享、多标签页串台、刷新靠猜
- 前进后退靠六处手写 `PopStateEvent` 合成（`App.tsx:1716` 等）
- 后端无法从 URL 做租户鉴权与审计；发布维度无处附着
- 双入口：`/` 与 `/editor/apps` 都判为目录；`/apps` 被 runtime 判 malformed
- 路由表散在 `src/editor/router.ts`、`packages/runtime/router.ts`、`App.tsx:1464-1496` 三处
- `requireSavedProject` 散在六个调用点，新增跳出路径必漏
- `panel-routes.ts:48` 的 `structure` 与 `App.tsx:1531` 的 `logic` 两个废弃值静默回退 outline，不可审计

**新方案用 appId 前置一次性解决以上全部**：URL 自包含应用标识，mode 表达状态，pageId 在 app 内复用。

---

## 2. 设计原则

| 原则 | 决定 | 理由 |
|---|---|---|
| appId 是根命名空间 | `/:appId/...` | 应用副本可复用 pageId；鉴权、审计、缓存键都能从第一段取 |
| mode 控制页面形态 | 中间段而非 query | 不同 mode 的渲染器、数据源、守卫、缓存策略都不同，适合路径级区分 |
| pageId 只在 app 内唯一 | 不做全局唯一约束 | 复制应用后页面 ID 保持不变，符合用户心智 |
| URL 是唯一真相源 | appId / mode / pageId / token 全在 URL | 内存与 localStorage 降级为派生缓存 |
| 态用 mode 不用前缀 | 不保留 `/editor/*` `/apps/*` | 四个 mode 就是四种态，前缀会重复表达同一件事 |
| appId 全局唯一 | 路径只放 appId，不放 tenantKey | 后端由 appId 反查 workspace 并鉴权；URL 不放双段租户 |
| canonical 唯一 | 一个语义一个路径，歧义路径直接 404 | 避免缓存分裂 |
| 重定向链长度 ≤ 1 | 旧路径直接落到最终 canonical | 历史栈与首屏延迟可预测 |

---

## 3. 完整路径表

图例：**落地** = P1–P3 实现；**占位** = 先定 route id 与参数契约，P4 实现视图；**仅重定向** = 只作兼容入口。

### 3.1 根路由与认证（根 shell）

| 路径 | route id | 用途 | 状态 |
|---|---|---|---|
| `/` | `root` | 已登录 → `/applications`；未登录 → `/login` | 落地 |
| `/applications` | `appCatalog` | 应用目录（唯一入口） | 落地 |
| `/login` | `login` | 登录页（JWT 15min + refresh httpOnly） | 占位 |
| `/auth/callback` | `auth.callback` | OIDC / 企业 SSO 回调 | 占位 |
| `/forbidden` | `error.forbidden` | 403 状态页 | 落地 |
| `/not-found` | `error.notFound` | 404 状态页 | 落地 |

### 3.2 应用命名空间 `/:appId/*`

#### 命名空间根

| 路径 | route id | 用途 | 状态 |
|---|---|---|---|
| `/:appId` | `app.root` | 应用命名空间根，只标识应用（不跳转、不渲染）；不属于任何 mode | 落地 |

#### 设计态：`editor`

| 路径 | route id | 用途 | 状态 |
|---|---|---|---|
| `/:appId/editor` | `editor.entry` | 设计态入口，重定向到入口页 | 落地 |
| `/:appId/editor/:pageId` | `editor.page` | 设计态画布，默认 `panel=outline` | 落地 |
| `/:appId/editor/:pageId?panel=pages` | `editor.page` | 页面面板 | 落地 |
| `/:appId/editor/:pageId?panel=materials` | `editor.page` | 组件面板 | 落地 |
| `/:appId/editor/:pageId?panel=data` | `editor.page` | 数据面板 | 落地 |
| `/:appId/editor/:pageId?panel=code` | `editor.page` | 代码面板 | 落地 |

约定：`outline` 是默认值且 canonical URL **省略** `?panel=outline`。`logic` / `structure` 不是合法 panel 值，判为 404。

#### 运行时：`workbench` 与 `preview`

| 路径 | route id | 用途 | 状态 |
|---|---|---|---|
| `/:appId/workbench` | `runtime.entry` | 应用正式环境运行态，指向当前 Pointer 的入口页 | 落地 |
| `/:appId/workbench/:pageId` | `runtime.page` | 应用正式环境运行态的指定页 | 落地 |
| `/:appId/preview/:pageId` | `preview.page` | 页面级草稿预览，需 `previewToken`（无应用级预览） | 落地 |

约定：

- `workbench` 只做一件事：指向当前已激活的 Pointer。不提供指定版本回放路径——历史版本的查看在发布管理（`/:appId/admin/releases`）里做，不占用运行时路由。
- `workbench` 读到的 Release 不可变、可缓存：`Cache-Control: public, max-age=60, stale-while-revalidate=300`；Pointer 切换后新链接指向新版本。
- `preview` 必须带 `previewToken`，`no-store`，token 短时有效（建议 5 分钟）且绑定 appId + draft hash；失效跳回 `editor` 重新签发。
- `previewToken` 是 URL 敏感值：只走 https、不写日志、不进 referrer（`Referrer-Policy: no-referrer`）。
- `workbench` 与 `preview` 共用同一个运行时渲染器，只按数据源切换（Pointer 指向的 Release vs draft + token），渲染逻辑不复制。

#### 应用管理：`admin`

| 路径 | route id | 用途 | 状态 |
|---|---|---|---|
| `/:appId/admin` | `appAdmin.overview` | 应用概览 | 落地 |
| `/:appId/admin/settings` | `appAdmin.settings` | 应用设置 | 落地 |
| `/:appId/admin/flows` | `appAdmin.flowList` | 流程列表 | 占位 |
| `/:appId/admin/flows/:flowId` | `appAdmin.flow` | 流程编辑器（Flowable 定义） | 占位 |
| `/:appId/admin/permissions` | `appAdmin.permissions` | 角色 / jcasbin 策略编辑 | 占位 |
| `/:appId/admin/rules` | `appAdmin.ruleList` | 规则列表 | 占位 |
| `/:appId/admin/rules/:ruleId` | `appAdmin.rule` | 规则编辑器（DMN 优先） | 占位 |
| `/:appId/admin/releases` | `appAdmin.releaseList` | 发布管理：版本列表 | 占位 |
| `/:appId/admin/releases/new` | `appAdmin.releaseNew` | 新建发布单 | 占位 |
| `/:appId/admin/releases/:releaseId` | `appAdmin.release` | 发布详情 / 状态机只读回显 | 占位 |

### 3.3 平台管理 `/admin/*`（占位）

| 路径 | route id | 用途 | 状态 |
|---|---|---|---|
| `/admin` | `admin.legacyRoot` | 重定向到 `/admin/overview` | 占位 |
| `/admin/overview` | `admin.overview` | 平台概览 | 占位 |
| `/admin/tenants` | `admin.tenants` | 租户列表 | 占位 |
| `/admin/tenants/:tenantKey` | `admin.tenant` | 租户详情 / 配额 | 占位 |
| `/admin/users` | `admin.users` | 用户管理 | 占位 |
| `/admin/roles` | `admin.roles` | 全局角色 | 占位 |
| `/admin/audit` | `admin.audit` | 审计日志 | 占位 |
| `/admin/flags` | `admin.flags` | Feature Flag 灰度 | 占位 |
| `/admin/compilers` | `admin.compilers` | compilerVersion 白名单 | 占位 |
| `/admin/releases` | `admin.releases` | 全局发布状态监控 | 占位 |

---

## 4. mode 语义与职责边界

| mode | 渲染器 | 数据源 | 守卫 | 缓存 | 可分享 |
|---|---|---|---|---|---|
| `editor` | 编辑器（画布 + 面板） | 浏览器草稿 | 必须 flush | no-store | 需权限 |
| `workbench` | 运行时渲染器 | 已激活 Pointer | 无 | 短 TTL | 按发布配置 |
| `preview` | 运行时渲染器（同一个） | draft + previewToken | 签发前 flush | no-store | token 持有者 |
| `admin` | 管理视图 | 控制面 API | 权限守卫 | no-store | 需权限 |

四种 mode 通过中间段控制，切换 mode 就是切换渲染器、数据源和守卫策略。同一 `pageId` 在四种 mode 下指向同一页面的不同形态，不需要四套页面定义。

**为什么 `workbench` 和 `preview` 都是运行时但分两个 mode**：数据源和缓存策略完全不同（已发布不可变 vs 草稿临时），URL 上区分才能让 CDN 和后端按 mode 做不同处理。

---

## 5. appId 保留字与副本语义

### 5.1 保留字

以下段不可作为 appId（创建和复制时校验，导入 Schema 时也校验）：

```
applications / login / auth / forbidden / not-found / admin
```

理由：这些是平台级路径的第一段。若 appId 为 `admin`，`/admin` 无法区分平台管理和应用命名空间。校验失败时给出明确错误："该 ID 为系统保留字，请使用其他 ID"。

### 5.2 创建副本

复制应用时：

- 生成新的全局唯一 appId，title 加"副本"后缀
- **pageId 全部保持不变**——这是 appId 前置的核心收益
- 深链从 `/:oldAppId/:mode/:pageId` 换成 `/:newAppId/:mode/:pageId`，只替换第一段
- 副本的 Draft 独立存储，不共享原应用的编辑状态

---

## 6. 路由边界规则

本方案是全新规划，源码尚未落地，**不设旧链接兼容层与迁移期**。URL 是工作上下文的唯一真相源；`directory.setActive(appId)` 保留存储副作用，但只能作为 URL 变化的下游 effect 调用，禁止"先 setActive 再写 URL"的反向驱动。

边界规则：

- URL 中 `:appId` 存在但用户无权 → 403 状态页，不回退默认应用
- `:pageId` 不属于该 app → `/:appId/admin` 并提示"页面不存在"，不静默选第一页
- `decodeURIComponent` 失败 → 404，不吞异常
- 应用改名 / 删除 → 成功后 `replace` 当前 URL 到新 appId 或目录
- `logic` / `structure` 不是合法 panel 值 → 判为 404，不静默归一

---

## 7. 深链 / 刷新 / 前进后退 / 未保存拦截

### 7.1 深链

URL 自包含：`appId` + `mode` + `pageId` + `panel` / `previewToken` 全在路径或受控 query 里。

Nginx 对三个边界做 SPA fallback（`/:appId/*` 与 `/admin/*`）：

```nginx
location /admin/ { try_files $uri /index.html; }
location / { try_files $uri /index.html; }
```

每条深链由 route loader 拉齐上下文再渲染：

- 设计态 loader：草稿 + 权限 + 材料契约
- `runtime.*` loader：Java 侧已激活 Pointer 指向的 Release
- `preview.*` loader：校验 previewToken + draft hash
- `admin.*` loader：控制面 API + 权限

### 7.2 刷新与关闭

- 设计态刷新：`beforeunload` 原生提示未保存；`pagehide` 里 `project.flush()` 是 best-effort（现有 `App.tsx:1785` 已挂，保持）
- 主路径是导航守卫 flush，不是 `beforeunload`
- 运行态刷新：按 appId + mode 重新解析 Pointer 或 token；token 失效跳回 `editor`

### 7.3 前进后退

废弃六处手写 `PopStateEvent` 合成与 `stopImmediatePropagation`。改为：

1. 浏览器 popstate → 路由解析器从 URL 解析出 route id + params + mode
2. 每次解析分配单调递增 `navigationId`
3. loader 异步结果携带自己的 `navigationId`；只有 `navigationId === 当前值` 才允许 commit
4. 跨 app 变化时销毁旧实例（先摘监听、再 dispose、确认静止）再挂新实例
5. `history.state` 只保留 router 内部字段与 `navigationId`，不放 appId

### 7.4 未保存拦截

`flush` 定义为原子序列：持久化当前 app 草稿 → 释放编辑锁 → 清理临时态。返回 `{ ok, error }`，不抛裸异常。守卫拿到 `ok: false` 留在原路由并显示错误。

| 触发 | 拦截 | flush | 历史行为 |
|---|---|---|---|
| 同 app 同 mode 切 page / panel | 无 | 否（草稿自动保存） | push |
| 同 app 切 mode（editor → preview） | `requireSavedProject` | 是 | push |
| 跨 app 导航 | `requireSavedProject` | 是 | push |
| 浏览器后退跨越 app | 路由守卫 | 是 | flush 失败则 replace 回原 URL |
| 刷新 / 关闭 tab | `beforeunload` 原生提示 | best-effort | 无 |
| 目标 app 无权限 | 403 状态页 | 否 | 禁止导航，不回退 |
| 应用改名 / 删除 | `requireSavedProject` | 是 | 成功后 replace |

"强制离开"逃生口：二次确认后放弃未保存改动，清掉临时态，必须显式点击。

---

## 8. 路由表集中与边界

### 8.1 集中位置

| 文件 | 职责 |
|---|---|
| `packages/contracts/src/routing.ts` | 跨端参数契约：`AppRef` / `PageRef` / `Mode` / `EditorContext` / `RuntimeContext`；Java 侧 OpenAPI 生成对应 DTO |
| `src/router/routes.ts` | **唯一路由清单**：`RouteDef[]`，含 `id / pattern / mode / auth / loader / guards / paramsSchema / searchSchema` |
| `src/router/path.ts` | 类型化路径生成器 `appPath(id, params, search)`；禁止字符串拼接 URL |
| `src/router/guards.ts` | `requireSavedProject` 上移后的全局守卫、403 守卫、导航并发控制 |
| `src/router/index.ts` | 唯一入口：边界匹配 + 认证 + workspace 解析 + 挂载 shell |

`src/App.tsx` 删除 pathname 五态判断与各处 `writeEditorHistory` 调用；`src/editor/router.ts`、`packages/runtime/router.ts` 从"自己定义路径"改为"引用 route id + 参数 schema 的薄适配层"，最终合并进 `src/router/path.ts`。

### 8.2 共享契约

共享的是**参数形状和资源标识**，不是路径字符串：

```ts
type Mode = 'editor' | 'workbench' | 'preview' | 'admin';
type AppRef = { appId: string };
type PageRef = AppRef & { pageId: string };
type EditorContext = PageRef & { panel: EditorPanelId };
type RuntimeContext = AppRef & {
  pageId: string;
  source: 'pointer' | 'draft';
  previewToken?: string;
};
```

编辑态到运行态的桥接只有一条：`editor` → flush → 签 `previewToken` → `preview` → 同一个运行时渲染器。`workbench` 直接读 Pointer，不经过桥接。

### 8.3 与微前端边界的对应

```
根 shell（Nginx + index.html）
  ├─ /:appId/{editor,admin}/*  → editor-shell / admin-shell
  ├─ /:appId/{workbench,preview}/* → runtime-shell
  └─ /admin/*                 → platform-admin-shell（占位）
```

边界从固定前缀改为按 mode 判定，但仍只有三类 shell，数量不变。现在只定义 `ShellBoundary` 契约（`id / match(route) / mount(el, ctx) / unmount() / onNavigate(to)`），**不实现远程加载**。ADR-0002 的触发条件未满足前不前置。

### 8.4 非功能预算

| 指标 | 目标 |
|---|---|
| 路由解析（含重定向） | P95 ≤ 10ms，纯本地计算 |
| flush 守卫 | P95 ≤ 300ms；超时按失败处理，留在原路由 |
| 深链到可交互 | P95 ≤ 2.2s（4G 中端机），loader 并发上限 1 / navigationId |
| 重定向链长度 | ≤ 1 |
| 首屏 JS | 边界 shell 各自 ≤ 180KB(gz) |

---

## 9. 能力缝三角

| 能力 | 定义 | 实现 | 消费者 | 失败语义 |
|---|---|---|---|---|
| 应用上下文解析 | `resolveAppContext(location)` → `AppRef + Mode` | `src/router/guards.ts` | 各 shell | 无权 → 403；malformed → 404 |
| 未保存拦截 | `flush(): {ok, error}` | `ProjectStorage` | 全局守卫 | `ok:false` → 留原路由并显示错误 |
| 草稿预览令牌 | `issuePreviewToken(appId, draftHash)` | Java 控制面 | `editor` → `preview` | 失效 → 回 `editor` 重签 |
| 发布指针解析 | `resolvePointer(appId, source)` | Java 控制面 | runtime loader | 指针不存在 → 404 |
| 微前端边界挂载 | `ShellBoundary` | 根 shell | 三类 shell | 未知 mode → 404 |

---

## 10. 分阶段实施与验收

### P0　契约与清单（不改运行时行为）

新增 §8.1 的六个文件；登记全部现有路径；生成类型化 path builder。
**验收**：路径快照测试通过；`grep -rn "pathname ===" src/App.tsx` 在 router 模块外为 0；构建通过，浏览器行为逐条一致。

### P1　appId 入路径

上线 canonical `/:appId/:mode/:pageId`；URL 成为工作上下文唯一真相源，删除 `history.state.dimluApplicationKey` 与 `activeAppId` 的驱动职责。
**验收**：

- 直接打开并刷新 `/:appId/editor/p1?panel=data` → 正确恢复 app / page / panel
- 两 tab 分别打开不同 app 深链，交替刷新，互不串台
- 无 appId 的路径一律 404，不猜默认应用
- 全仓 grep `dimluApplicationKey` 作为真相源读取为 0

### P2　守卫与生命周期收敛

`requireSavedProject` 上移到 `guards.ts`；flush 结构化；`navigationId` 上线；删手写 PopStateEvent。
**验收**：

- 跨 app / 切 mode 前项目未保存 → 拦截；flush 成功才跳转；失败留原路由
- 快速连续后退 3 次跨 3 个 app → 最终视图与 URL 一致，无旧 app 数据串入
- 无权 appId → 403，不回退
- 进入 preview 前草稿已落盘，token 与 draftHash 匹配

### P3　运行态与发布维度统一

上线 `workbench` / `preview`；Nginx fallback 与缓存头落地。
**验收**：

- `workbench` 只渲染当前 Pointer 指向的 Release；Pointer 切换后新链接生效，运行时无独立版本路径
- `workbench` 短 TTL；`preview*` no-store
- preview token 过期刷新 → 回 `editor` 重签，不白屏
- 运行态深链刷新、前进后退可用

### P4　新引擎与治理落地

`flows` / `permissions` / `rules` / `releases` 从占位转实现；`/admin/*` 落地。
**验收**：

- 每条新路由有唯一 route id、继承全局守卫、路径只来自 `path.ts`
- 三类 shell 数量不变，无新增 boundary，新引擎不引入远程加载
- `admin.flow` 深链刷新恢复到同一 flowId

---

## 11. 本次不做

- 不改源码；本文只定义路径表、迁移与验收
- 不引入远程微前端加载、qiankun / module-federation、组件级微前端
- 不启用 Spring Cloud 治理组件（注册中心、配置中心、网关服务、熔断）；框架采用 Spring Cloud 技术栈但初期单 JAR（见 ADR-0003）
- 不设计 Flowable / jcasbin / Drools 内部数据模型
- 不做 SSR；应用页面维持浏览器 CSR
- 不设 `run` mode；已发布运行由 `workbench` 承担

---

## 12. 端到端验证（P1 后执行）

1. 清空浏览器存储，访问 `/` → `/applications`，目录渲染
2. 打开应用进入页面，地址应为 `/:appId/editor/:pageId`（无 panel = outline）
3. 侧栏切 pages / materials / data / code，query 的 panel 同步；后退逐步回退
4. 地址栏输入无 appId 的路径 → 404，不猜默认应用
5. 两 tab 打开不同 app 深链，交替刷新，各自保持自己的应用
6. tab A 修改页面不保存，点目录切到 tab B 的应用 → 拦截；保存后再切成功
7. 访问 `/:appId/workbench` → 渲染当前 Pointer 指向的已发布应用
8. 从设计态进页面级预览 → `/:appId/preview/:pageId?previewToken=...`；删 token 刷新 → 回 `editor`
9. Nginx 直接请求 `/:appId/editor/<pageId>` → 返回 index.html，不是 404
10. 复制应用 → 新 appId，pageId 保持不变；两个应用的 `/:appId/editor/home` 互不干扰

---

## 13. 待确认

| 议题 | 当前采用 | 备注 |
|---|---|---|
| 设计态 mode 命名 | `editor`（2026-11-29 由 `disign` 更名） | P1 落地前无兼容负担；按当前 canonical 实现即可 |
| `workbench` 语义 | 已发布运行（承担原 `run` 职责） | 非传统"工作台编辑器"；设计态是 `editor` |
| 平台管理 `/admin/*` | 保留，与应用级 `/:appId/admin/*` 并存 | 保留字规则保证不冲突 |
| 预览粒度 | 仅页面级 `/:appId/preview/:pageId` | 已删除应用级 `/:appId/preview` |
