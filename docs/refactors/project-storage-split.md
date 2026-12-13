# project-storage.ts 拆分设计

- 作者：首席架构师 高见远（mvp-dev-expert-team-architect）
- 日期：2026-12（dimlu-refactor-pstorage）
- 对象：`packages/editor/project-storage.ts`（660 行，G03 红线 300 行）
- 性质：纯结构重构，**行为零变化**（不改任何导出语义、不改 localStorage key、不改存储行为）
- 状态：设计稿，待主理人批准后由工程执行

---

## 1. 拆分前职责分析（按现状行号）

通读 660 行后识别出 4 个内聚块，边界清晰、依赖单向：

| # | 内聚块 | 行号 | 行数 | 职责 | 内部依赖 |
|---|--------|------|------|------|----------|
| A | 类型与常量 | 19–59 | 41 | `PROJECT_STORAGE_KEY`、`emptyApplicationSchema`、`ProjectStorageAdapter`、`SavedProject`、`ProjectStorageSnapshot`、`draftIfMatch`，以及文件内私有工具 `message`/`object`/`schemaBytes` | 仅类型依赖：document、registry、schema/types、draft-remote |
| B | Legacy 兼容/迁移 | 61–146 | 86 | `restoreProjectDocument`（ui.heading → ui.text 一次性迁移，79 行）+ `browserProjectStorage` 惰性 localStorage 适配器 | 依赖 A 的 `object` 工具与 `ProjectStorageAdapter` |
| C | ProjectStorage 类·本地生命周期 | 148–360 + `cacheLocal`(364–380) | ~230 | 构造恢复（版本校验/受保护态）、快照发布订阅、debounce 调度、`flush`/`retry`/`bindDocument`/`confirmReplacement`/`reset`、`cacheLocal` 离线缓存写入 | 依赖 A（类型+工具）、B（`restoreProjectDocument`）、draft-remote 的 `OFFLINE_REMOTE_STATE` |
| D | ProjectStorage 类·远端权威草稿路径 | 382–659（除 `cacheLocal`） | ~268 | `hydrateFromRemote`/`commitImport`/`confirmImport`/`skipImport`/`saveRemote`/`performRemoteSave`/`attachRemote`/`resolveRemoteConflict`/`recordConflict`/`isRemoteDraftPublishable`/`getRemoteAppId`（If-Match 状态机与冲突三选一） | 依赖 A、B、C；draft-remote 的 `asDraftConflict` 与端口类型 |

关键结构事实：

1. C 与 D 是**同一个类的两段**（`ProjectStorage`，148–659），不是两个类。按职责切分的最小风险路径是**基类/子类纵向拆分**，而不是抽 Controller 组合对象（组合需要把 8 个私有可变字段与 `dirty` 标志跨对象共享，行为漂移风险显著更高，见 §4 方案对比）。
2. `schedule()`（C 块）反向调用 D 块的 `isRemoteDraftPublishable()`（L280、L289 经 timer 回调）与 `saveRemote()`（L289）。拆分后基类需以**零运行时成本**的类型声明（`protected declare`）保住这两处调用点——这是纯类型层改动，发射代码不变。
3. `cacheLocal` 同时被 C 块（schedule 冲突路径 L274、flush 冲突路径 L300）和 D 块（保存/导入后写缓存）使用，判定为**基类职责**（localStorage 缓存写入属于本地生命周期），归入 C 块文件。
4. 文件头已存在对 `./draft-remote` 的 re-export（L11–17：`asDraftConflict`、`ConflictChoice`、`DraftConflictState`、`DraftRemoteStore`、`RemoteDraftState`）， barrel 必须原样保留。
5. 存在 2 处测试以 `vi.mock('../packages/editor/project-storage', importOriginal)` + `class extends actual.ProjectStorage` 方式做透明构造器旁证（`tests/canvas-stage-app.test.tsx:21`、`tests/local-clipboard-app.test.tsx:21`）。**所有调用方必须继续从 barrel 模块导入**，否则 mock 不生效，测试行为改变。

## 2. 目标文件清单（packages/editor/ 内，5 个文件）

拆分后每个文件 ≤300 行（G03），全部位于 packages/editor，无新增对外依赖，packages→src 零反向依赖不变。

| 目标文件 | 职责 | 来源行号 | 行数预估 |
|----------|------|----------|----------|
| `project-storage.ts`（原文件改造为 barrel） | 聚合入口：re-export §2.1–§2.4 全部公开名 + draft-remote 五个名（原 L11–17 原样保留） | L11–17 + re-export 块 | ~45 |
| `project-storage-types.ts` | A 块：存储键、空 schema 工厂、适配器/快照/SavedProject 类型、`draftIfMatch`；`message`/`object`/`schemaBytes` 以 `@internal` 导出供同包模块复用（不经 barrel 对外暴露） | L19–59 | ~55 |
| `project-storage-legacy.ts` | B 块：`restoreProjectDocument` legacy 迁移 + `browserProjectStorage` | L61–146 | ~92 |
| `project-storage-local.ts` | C 块：`export class ProjectStorageCore`（本地生命周期全量 + `cacheLocal`）。远端互调点以 `protected declare isRemoteDraftPublishable: () => boolean;`、`protected declare saveRemote: () => Promise<boolean>;` 声明（零发射）。原 `private` 字段中被子类读写的 10 个（`remote`/`appId`/`remoteVersion`/`remoteSavedSchema`/`remoteLoading`/`remoteImporting`/`remoteSaveInFlight`/`registry`/`snapshot`/`dirty` 等）改 `protected`——仅类型层收紧变化，运行时一致 | L148–360 + L364–380 | ~245 |
| `project-storage-remote.ts` | D 块：`export class ProjectStorage extends ProjectStorageCore`，原样搬移全部远端方法（arrow 属性写法不变） | L382–659（除 `cacheLocal`） | ~285 |

对外公开名唯一出口仍是 `project-storage.ts`（barrel）。`ProjectStorageCore` 不从 barrel 导出，仅为包内拆分载体。

### 2.1 行为等价性论证（子类拆分为何零行为变化）

- TypeScript `private`/`protected` 是编译期擦除的，字段→`protected` 不改变任何发射物；`protected declare` 声明不发射任何代码。
- 构造顺序：`ProjectStorage extends ProjectStorageCore` 时，先完成基类字段初始化 + 基类构造体（与现状 L168–223 逐行一致），再初始化子类 arrow 属性。已核实基类构造体不调用任何子类成员（构造体内只用 `restoreSelection` 与 `this.remote`/`OFFLINE_REMOTE_STATE`），`saveRemote`/`isRemoteDraftPublishable` 仅在构造完成后的 timer 回调与显式调用链上触达，无初始化时序窗口。
- 方法全部为**逐字搬移**，不改函数体；导出名集合、方法签名、arrow 属性的 `this` 绑定语义均不变。
- `vi.mock` 透明子类在 barrel 上继续 `class extends actual.ProjectStorage`（现在是 remote 模块的子类），旁证构造器捕获的 `getSnapshot().document` 时序不变。

### 2.2 行数风险与预案

`project-storage-remote.ts` 预估 285 行，余量 ~15 行。若实现时超 300：将 `recordConflict`（8 行）+ `resolveRemoteConflict`（24 行）下沉为一个包内 `project-storage-conflict.ts`，barrel 侧不动。不允许用"压行"或删注释换行数。

## 3. 重导出策略：保留 `project-storage.ts` 为聚合入口（方案一）

二选一中**选择 barrel 重导出**，理由：

1. **调用方改动量为零**：审计到的调用方为 9 个源码文件 + 25 个测试文件，全部 `from '...project-storage'`（清单见 §3.1）。保留 barrel 意味着这些 import 一行都不用改——改动面越小，2528 用例零回归的置信度越高。
2. **vi.mock 依赖模块Specifier**：2 处 `vi.mock('../packages/editor/project-storage', importOriginal)` 按 specifier 拦截。若改为"改调用方 import 深层模块"，App.tsx 将绕过 mock，`tests/canvas-stage-app.test.tsx` 与 `tests/local-clipboard-app.test.tsx` 的旁证失效，构成隐性测试行为变化——违反硬约束 1。
3. 改 import 的方案（方案二）收益仅是"barrel 文件消失"，但需要 34 个文件的机械改动 + 全量回归，代价/收益不成比例。barrel ~45 行，远低于 300 行红线，不构成 G03 负担。

配套纪律（写入执行清单）：**任何后续新代码不得绕过 barrel 直接 import 深层模块**，避免 vi.mock 失效；`@internal` 工具（`message`/`object`/`schemaBytes`）仅限 packages/editor 包内引用。

### 3.1 调用方清单（拆分后改动量 = 0，仅审计备案）

源码（9）：

| 调用方 | 导入项 |
|--------|--------|
| `packages/editor/application-directory.ts` | PROJECT_STORAGE_KEY、emptyApplicationSchema、restoreProjectDocument、ProjectStorageAdapter(type)、SavedProject(type) |
| `src/App.tsx` | ProjectStorage、browserProjectStorage、emptyApplicationSchema、ProjectStorageAdapter(type)、ProjectStorageSnapshot(type) |
| `src/api/publish.ts` | ProjectStorage(type) |
| `src/api/directory-remote.ts` | ProjectStorageAdapter(type) |
| `src/api/app-identity.ts` | ProjectStorageAdapter(type) |
| `src/editor/ProjectMenu.tsx` | ProjectStorage、ProjectStorageSnapshot(type) |
| `src/editor/PageManagementHome.tsx` | ProjectStorage、ProjectStorageSnapshot(type) |
| `src/editor/DraftConflictDialog.tsx` | ProjectStorage(type) |
| `src/editor/ApplicationSettingsHome.tsx` | ProjectStorage、ProjectStorageSnapshot(type) |

测试（34，全部保留原 import，其中 2 处含 vi.mock 透明旁证）：styles、session-fragments-document、canvas-stage-app、runtime-route-drawer、canvas-context-menu、application-directory、app-identity、purchase-management、publish-workflow、project-storage、project-storage-app、project-storage-acceptance、node-name-schema、node-lock-hidden、multiselection-storage、log-focus-hover、log-definition-app-acceptance、local-history-app、local-clipboard-strict-diagnostic、local-clipboard-app、legacy-project、keyboard-delete-app、escape-overlay、editor-page-management-ui、editor-page-management-handlers、editor-page-entry、drag-react、draft-conflict、draft-conflict-dialog、directory-remote、cycle-011-purchase-acceptance、cycle-008-style-acceptance、clipboard-ui、clipboard-storage。（以 `grep "from '.*project-storage'"` 实测为准，执行时逐文件核对 import 为 0 diff。）

## 4. 被否方案（备选记录）

| 方案 | 代价 | 判定 |
|------|------|------|
| 方案二：不留 barrel，34 个调用方改 import 深层模块 | 34 文件机械改动；2 处 vi.mock 失效导致测试行为变化；回归面扩大一倍 | 否决 |
| 方案三：组合式拆分（RemoteDraftController 独立对象，host 接口回调） | `dirty`/`remoteVersion`/`remoteSavedSchema` 等 8 个可变字段跨对象共享，host 接口 ≥10 个回调；等价性论证难度高，行为漂移风险最大 | 否决 |
| 方案四：仅抽出类型与 legacy（纯函数外移），类保持一体 | 文件仍 ~535 行，超 G03 红线 78% | 否决 |

## 5. 回归验证清单（验收线，全绿才算完成）

| # | 验证项 | 命令/方式 | 通过标准 |
|---|--------|-----------|----------|
| 1 | 全量测试零回归 | `npm test`（vitest run） | 2528 用例零失败、零新增 skip/only |
| 2 | 类型闭包 | `npm run build`（含 `tsc --noEmit`） | 0 错误 |
| 3 | 工程门禁 | `python3 scripts/gates/gates_engineering.py --min-sev P0` | 0/38，G03 filesize 全仓无新违规（5 个新文件均 ≤300 行） |
| 4 | P2 批次定向行为用例（远端权威路径 + 冲突三选一 + If-Match） | `npx vitest run tests/draft-conflict.test.ts tests/draft-conflict-dialog.test.tsx tests/project-storage.test.ts tests/project-storage-app.test.tsx tests/project-storage-acceptance.test.tsx` | 全绿，断言无修改 |
| 5 | vi.mock 旁证回归 | `npx vitest run tests/canvas-stage-app.test.tsx tests/local-clipboard-app.test.tsx` | 全绿，证明 barrel 上透明子类仍生效 |
| 6 | 导出面 diff 审计 | 对拆分前后 `project-storage.ts` 的导出名集合做 diff（含 `export {} from './draft-remote'` 五项） | 集合完全相等 |
| 7 | localStorage key 审计 | grep `dimlu.workbench.` | 与拆分前完全一致（PROJECT_STORAGE_KEY 与 tombstone 键 `dimlu.workbench.imported.v1:*`） |
| 8 | 分层纪律 | 复核新文件 import 闭包 | 无 packages→src 依赖；`@internal` 工具未被包外引用 |

## 6. 执行注意（给工程的红线）

1. 方法体**逐字搬移**，禁止顺手重命名/重排/改注释语义。
2. 基类字段 `private`→`protected` 仅限 §2 表列出的子类确需读写的字段，不扩大化。
3. `protected declare` 两处是唯一允许的"新增"代码，且不得发射运行时对象。
4. barrel 中 draft-remote 的五个 re-export 原样保留（`DraftConflictState` 当前虽无外部经 barrel 消费，仍是既有导出面，不删）。
5. 执行完成后按 §5 顺序跑验证，任何一项不绿即回滚重做，不做补丁式修复。
