// dimlu-ext CLI 命令实现（P4-SPEC §7.2）：纯函数 + 结构化输出，便于测试。
// 失败逐条输出 文件:行:规则，不用空 catch、不静默兜底（§9.2/§9.3）。
import { existsSync, mkdirSync, readFileSync, readdirSync, writeFileSync, cpSync } from 'node:fs';
import { join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { createHash } from 'node:crypto';
import Ajv from 'ajv';
import { checkExtensionPackage, formatIssue } from '../../extension-sdk/src/policy/index.ts';
import { BUILTIN_MATERIAL_TYPES } from '../../extension-sdk/src/builtin-types.ts';
import { HOST_VERSION, SDK_VERSION, type ExtensionIssue } from '../../extension-sdk/src/types.ts';

export interface CommandResult {
  ok: boolean;
  output: string;
  issues?: readonly ExtensionIssue[];
  descriptor?: Record<string, unknown>;
}

/**
 * 路径解析：Node 直跑时用 import.meta.url 定位仓库；vm/vitest 下 import.meta.url 不是 file scheme，
 * 回退到项目根（CLI 与测试均从仓库根调用）。两条路径都是仓库内固定位置，不含网络。
 */
function repoPath(importRelative: string, cwdRelative: string): string {
  try {
    const url = new URL(importRelative, import.meta.url);
    if (url.protocol === 'file:') return fileURLToPath(url);
  } catch {
    /* 非 file scheme（如测试 worker）走 cwd 回退 */
  }
  return resolve(process.cwd(), cwdRelative);
}
const TEMPLATE_ROOT = repoPath('../../../templates/material-starter/', 'templates/material-starter');
const SCHEMA_PATH = repoPath('../../extension-sdk/schema/extension.v0.1.json', 'packages/extension-sdk/schema/extension.v0.1.json');

function fail(issues: readonly ExtensionIssue[], prefix: string): CommandResult {
  return { ok: false, output: [prefix, ...issues.map(formatIssue)].join('\n'), issues };
}

function readJson(path: string): unknown {
  return JSON.parse(readFileSync(path, 'utf8')) as unknown;
}

function sourceFiles(dir: string): { file: string; content: string }[] {
  const srcDir = join(dir, 'src');
  if (!existsSync(srcDir)) return [];
  // F-03：递归扫描 src 全子树（原实现只读顶层，深层源码可绕过 AST lint）。
  // withFileTypes 区分目录与文件，相对路径用正斜杠保证 issue 的 file 字段跨平台一致。
  const collect = (absDir: string, relDir: string): { file: string; content: string }[] => {
    const out: { file: string; content: string }[] = [];
    for (const entry of readdirSync(absDir, { withFileTypes: true })) {
      const abs = join(absDir, entry.name);
      const rel = relDir ? `${relDir}/${entry.name}` : entry.name;
      if (entry.isDirectory()) out.push(...collect(abs, rel));
      else if (entry.isFile() && /\.(ts|tsx|js|jsx)$/.test(entry.name)) {
        out.push({ file: `src/${rel}`, content: readFileSync(abs, 'utf8') });
      }
    }
    return out;
  };
  return collect(srcDir, '');
}

/** dimlu-ext init：从 material-starter 复制骨架；目录已存在则拒绝覆盖并指名路径。 */
export function initCommand(target: string, templateRoot = TEMPLATE_ROOT): CommandResult {
  const dest = resolve(target);
  if (existsSync(dest))
    return { ok: false, output: `init 拒绝覆盖已存在目录：${dest}（请先删除或换路径）` };
  mkdirSync(dest, { recursive: true });
  cpSync(templateRoot, dest, { recursive: true });
  return { ok: true, output: `已生成扩展包骨架：${dest}\n下一步：编辑 extension.descriptor.json 与 src/index.tsx，然后运行 dimlu-ext validate` };
}

/** dimlu-ext validate：离线跑 extension.v0.1.json schema + extension policy lint。 */
export function validateCommand(dir: string): CommandResult {
  const root = resolve(dir);
  const descriptorPath = join(root, 'extension.descriptor.json');
  if (!existsSync(descriptorPath))
    return { ok: false, output: `validate 找不到 extension.descriptor.json：${descriptorPath}` };
  let descriptor: unknown;
  try {
    descriptor = readJson(descriptorPath);
  } catch (error) {
    return { ok: false, output: `validate descriptor JSON 解析失败：${(error as Error).message}` };
  }

  const schema = JSON.parse(readFileSync(SCHEMA_PATH, 'utf8'));
  const ajv = new Ajv({ allErrors: true, strict: false });
  const shape = ajv.compile(schema);
  // knownTypes 带 builtin 29 type（F-2）：type 碰撞在 CLI 阶段就报 E-EXT-08，
  // 不再等到宿主 collect 才拦截（validate 对宿主契约不假绿）。
  const issues: ExtensionIssue[] = checkExtensionPackage(descriptor, sourceFiles(root), {
    hostVersion: HOST_VERSION,
    sdkVersion: SDK_VERSION,
    knownTypes: [...BUILTIN_MATERIAL_TYPES],
  });
  // policy 先给逐条 E-EXT 规则，schema 结构错误作为补充；两者都列，不合并不静默。
  if (!shape({ schemaVersion: '0.1.0', extensions: [descriptor] }))
    for (const e of shape.errors ?? [])
      issues.unshift({ file: 'extension.descriptor.json', line: 0, rule: `schema.${e.keyword}`, message: `${e.message} ${JSON.stringify(e.params)}` });
  if (issues.length) return fail(issues, 'validate 未通过：');
  return { ok: true, output: `validate 通过：${descriptorPath} + ${sourceFiles(root).length} 个源码文件` };
}

/** sha256 产物指纹（闸门三的构建期来源；同域静态资源由宿主 bundler 产出）。 */
export function sha256Hex(bytes: Uint8Array): string {
  return `sha256:${createHash('sha256').update(bytes).digest('hex')}`;
}

/** dimlu-ext build：validate → 编译产物 → 计算 codeHash → 产出可登记 Descriptor。 */
export function buildCommand(dir: string): CommandResult {
  const validated = validateCommand(dir);
  if (!validated.ok) return validated;
  const root = resolve(dir);
  const distDir = join(root, 'dist');
  const entry = join(distDir, 'index.js');
  if (!existsSync(entry))
    return { ok: false, output: `build 找不到构建产物：${entry}（请先由宿主 bundler 产出 dist/index.js）` };
  const codeHash = sha256Hex(new Uint8Array(readFileSync(entry)));
  const descriptor = readJson(join(root, 'extension.descriptor.json')) as Record<string, unknown>;
  descriptor.codeHash = codeHash;
  descriptor.materials = (descriptor.materials as Record<string, unknown>[]).map((m) => ({ ...m, codeHash }));
  writeFileSync(join(distDir, 'extension.descriptor.json'), `${JSON.stringify(descriptor, null, 2)}\n`, 'utf8');
  return {
    ok: true,
    output: `build 通过：codeHash=${codeHash}\n可登记 Descriptor：${join(distDir, 'extension.descriptor.json')}`,
    descriptor,
  };
}

/** dimlu-ext preview：仅检查本地宿主 dev server 可达；不可达报错退出，不静默降级。 */
export async function previewCommand(
  dir: string,
  host = 'http://127.0.0.1:5173',
  probe: (url: string, signal: AbortSignal) => Promise<number> = async (url, signal) => {
    const response = await fetch(url, { method: 'HEAD', signal });
    return response.status;
  },
): Promise<CommandResult> {
  const root = resolve(dir);
  if (!existsSync(join(root, 'extension.descriptor.json')))
    return { ok: false, output: `preview 找不到扩展包：${root}` };
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), 3000);
  try {
    const status = await probe(host, controller.signal);
    if (status >= 400) return { ok: false, output: `preview 宿主不可达：${host} 返回 ${status}` };
    return { ok: true, output: `preview 宿主可达：${host}\n请用 npm link 挂载扩展包后，在宿主 allowlist 指向 ${root}` };
  } catch (error) {
    return { ok: false, output: `preview 宿主不可达：${host}（${(error as Error).message}）` };
  } finally {
    clearTimeout(timer);
  }
}
