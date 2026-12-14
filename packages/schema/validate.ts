import Ajv from 'ajv';
import { applicationJsonSchema } from './schema';
import {
  matchesType,
  type ApplicationSchema,
  type Issue,
} from './types';
import { validatePage } from './validate-page';
import type { Registry } from '../runtime/registry';
import { compileValue } from '../runtime/expression';
import { withApplicationMethods } from '../runtime/application-methods';
import { checkDescriptor } from '../extension-sdk/src/policy/descriptor.ts';
import {
  DIMLU_EXTENSIONS_KEY, EXTENSION_SCHEMA_VERSION, HOST_VERSION, SDK_VERSION,
} from '../extension-sdk/src/types.ts';

/**
 * 扩展声明校验（P4-SPEC §5.1 / AC-EX-02/05/09/10/11）：
 * 只在出现 dimlu:extensions 时运行，规则复用 TS 权威 policy；与 node sidecar 同一链路。
 * 存量应用无该扩展位 → 零分支、零回归。
 */
function validateExtensionDeclarations(app: ApplicationSchema, registry: Registry, add: (path: string, code: string, message: string) => void): void {
  const claim = app.extensions?.[DIMLU_EXTENSIONS_KEY];
  if (claim === undefined) return;
  const base = `/extensions/${DIMLU_EXTENSIONS_KEY}`;
  if (!claim || typeof claim !== 'object' || Array.isArray(claim)) {
    add(base, 'invalid_descriptor', '扩展声明必须是对象');
    return;
  }
  const declaration = claim as { schemaVersion?: unknown; extensions?: unknown };
  if (declaration.schemaVersion !== EXTENSION_SCHEMA_VERSION)
    add(`${base}/schemaVersion`, 'invalid_descriptor', `期望 ${EXTENSION_SCHEMA_VERSION}，实际 ${String(declaration.schemaVersion)}`);
  if (!Array.isArray(declaration.extensions)) {
    add(`${base}/extensions`, 'invalid_descriptor', 'extensions 必须是数组');
    return;
  }
  const knownTypes = Object.keys(registry.components ?? {});
  const knownIds: string[] = [];
  declaration.extensions.forEach((descriptor, index) => {
    const at = `${base}/extensions/${index}`;
    const issues = checkDescriptor(descriptor, { hostVersion: HOST_VERSION, sdkVersion: SDK_VERSION, knownIds, knownTypes }, at);
    for (const issue of issues) {
      // issue.message 以 "/字段: ..." 开头，映射回 JSON Pointer；指名字段而非笼统报错。
      const field = /^(\/(?:\w|\/|-|_|\d)+):/.exec(issue.message)?.[1] ?? '';
      add(`${at}${field}`, issue.rule, issue.message);
    }
    if (descriptor && typeof descriptor === 'object' && !Array.isArray(descriptor)) {
      const d = descriptor as { id?: unknown; materials?: { type?: unknown }[] };
      if (typeof d.id === 'string') knownIds.push(d.id);
      for (const material of d.materials ?? []) if (typeof material?.type === 'string') knownTypes.push(material.type);
    }
  });
}

const ajv = new Ajv({ allErrors: true, strict: false });
const shape = ajv.compile(applicationJsonSchema);

export function validateApplication(input: unknown, registry: Registry): Issue[] {
  if (!shape(input))
    return (shape.errors ?? []).map((e) => ({
      path: e.instancePath || '/',
      code: `shape.${e.keyword}`,
      message: `${e.message ?? '结构错误'} ${JSON.stringify(e.params)}`,
    }));
  const app = input as ApplicationSchema;
  const issues: Issue[] = [];
  const add = (path: string, code: string, message: string) => issues.push({ path, code, message });
  validateExtensionDeclarations(app, registry, add);
  const methodIds = new Set<string>();
  for (const [index, method] of (app.methods ?? []).entries()) {
    if (methodIds.has(method.id))
      add(`/methods/${index}/id`, 'method.id', `重复应用方法 ID ${method.id}`);
    methodIds.add(method.id);
  }
  try {
    registry = withApplicationMethods(app, registry);
  } catch (error) {
    add('/methods', 'method.compile', `应用方法编译失败：${(error as Error).message}`);
  }
  const pageIds = new Set<string>();
  for (const [kind, dependencies] of Object.entries(app.dependencies)) {
    const entries = registry[kind as keyof Registry] ?? {};
    for (const [id, version] of Object.entries(dependencies)) {
      if (!Object.hasOwn(entries, id))
        add(`/dependencies/${kind}/${id}`, 'dependency.missing', `未注册 ${id}`);
      else if (entries[id].version !== version)
        add(
          `/dependencies/${kind}/${id}`,
          'dependency.version',
          `${id} 需要 ${version}，实际 ${entries[id].version}`,
        );
    }
  }
  const sharedIds = new Set<string>();
  for (const [index, source] of (app.sharedDataSources ?? []).entries()) {
    const at = `/sharedDataSources/${index}`;
    if (sharedIds.has(source.id)) add(at, 'source.id', `重复共享数据源 ID ${source.id}`);
    sharedIds.add(source.id);
    const contract = registry.transports?.[source.transport];
    if (!contract) add(`${at}/transport`, 'transport.missing', `未注册 transport ${source.transport}`);
    if (!Object.hasOwn(app.dependencies.transports ?? {}, source.transport))
      add(`${at}/dependency`, 'dependency.undeclared', `transport ${source.transport} 未声明依赖`);
    if (contract && !matchesType(source.initial, contract.output))
      add(`${at}/initial`, 'source.type', `初始值需要 ${contract.output}`);
    for (const [key, binding] of Object.entries(source.input)) {
      if (contract) {
        if (!Object.hasOwn(contract.input, key))
          add(`${at}/input/${key}`, 'source.input', `未知数据源参数 ${key}`);
        else if (
          binding.kind === 'literal' &&
          !matchesType(binding.value, contract.input[key].type)
        )
          add(`${at}/input/${key}`, 'source.type', `数据源参数 ${key} 类型错误`);
      }
      try {
        if (compileValue(binding).usesScope)
          add(`${at}/input/${key}`, 'source.scope', '共享数据源 input 不能读取 scope');
      } catch {
        /* shape validation already rejected malformed bindings */
      }
    }
  }
  app.pages.forEach((page, pageIndex) => {
    const base = `/pages/${pageIndex}`;
    if (pageIds.has(page.id)) add(base, 'id.duplicate', `重复页面 ID ${page.id}`);
    pageIds.add(page.id);
    validatePage(page, base, { app, registry, add });
  });
  if (!pageIds.has(app.entryPageId)) add('/entryPageId', 'page.missing', '入口页面不存在');
  return issues;
}
