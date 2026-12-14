# @acme/dimlu-chart（扩展包模板骨架）

由 `dimlu-ext init` 生成，演示一个最小的 bundled 物料扩展。

## 文件

- `extension.descriptor.json`：Descriptor（签名声明；`codeHash` 由 `dimlu-ext build` 回填）
- `src/index.tsx`：物料组件，`defineMaterial(type, render, contract)` 声明
- `tsconfig.json`：编译到 `dist/index.js`

## 校验与构建

```bash
node --experimental-strip-types packages/extension-cli/src/main.ts validate .
node --experimental-strip-types packages/extension-cli/src/main.ts build .
```

`build` 会计算 `dist/index.js` 的 sha256，回写包级与物料级 `codeHash`，产出
`dist/extension.descriptor.json` 供宿主登记。

## 边界

- 纯渲染：只能读 props / `useBinding()` 注入的数据；`validate` 会拒绝 `fetch`/存储/未消毒 HTML。
- 图标只用 `lucide-react`；不得引入第二套图标库或 emoji 作图标。
- `trust` 只能是 `bundled`；`sandboxed` 本批不实现。
- 不直连数据 / 开放 API；不读任何凭据或环境变量。
