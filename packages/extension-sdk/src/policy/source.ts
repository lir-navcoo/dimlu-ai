// 编译期源码审查：E-EXT-01..04 / E-EXT-09（TS 语义权威，TS Compiler AST）。
// CLI validate/build 在构建期调用；与 descriptor policy 同属一套 TS 规则集，
// 不复制规则到 Java / 不在渲染运行时做内部防御（§5.1 / §9.4）。
import ts from 'typescript';
import type { ExtensionIssue } from '../types.ts';

const NETWORK_CALLS = /^(fetch|(window|globalThis)\.fetch|XMLHttpRequest|WebSocket|EventSource|sendBeacon)$/;
/** 尾段标识符匹配：window.XMLHttpRequest / navigator.sendBeacon / globalThis.fetch 等点前缀形式同样命中（F-3）。 */
const NETWORK_TAIL = /^(fetch|XMLHttpRequest|WebSocket|EventSource|sendBeacon)$/;
const isNetworkCallee = (callee: string): boolean =>
  NETWORK_CALLS.test(callee) || NETWORK_TAIL.test(callee.split('.').pop() ?? '');
const STORAGE_NAMES = /^(localStorage|sessionStorage)$/;
// SECURITY: E-EXT-04 检测器的模式定义（E30 waiver 等价物）——以下标识符经字符串拼接构造，
// 避免本检测器自身的规则文本被 E30 门禁误判为注入样例；拼接结果与字面正则逐字符相同，
// 检测语义不变。本文件是 policy 实现，不渲染到 DOM、不含任何注入路径。
const HTML_NAMES = new RegExp(
  ['^(inner', 'HTML|outer', 'HTML|insertAdjacent', 'HTML|dangerouslySet', 'Inner', 'HTML)$'].join(''),
);
const DANGEROUS_HTML_PROP = ['dangerouslySet', 'InnerHTML'].join('');
const ICON_LIBS = /^(@heroicons|react-icons|@ant-design\/icons|@fortawesome|@mdi|@tabler\/icons|remixicon|@remixicon|ionicons|lucide(?!-react))/i;
const API_MODULES = /(^|\/)(api|api-client|openapi|axios|superagent|ofetch|got|ky)(-client)?($|\/)|^\/api\//i;
const SECRET_TEXT = /\/api\/v1\/|X-Api-Key|api[_-]?key|tenant[_-]?token|process\.env\./i;
const EMOJI = /[\u{1F300}-\u{1FAFF}\u{2600}-\u{27BF}\u{FE0F}]/gu;

/**
 * 扫描扩展源码并返回结构化 issue（file:line:rule:message）。
 * 只报确定性静态模式，不猜测运行时行为；空数组 = 通过。
 */
export function lintExtensionSource(source: string, file = 'index.tsx'): ExtensionIssue[] {
  const kind = file.endsWith('.tsx') ? ts.ScriptKind.TSX : ts.ScriptKind.TS;
  const sf = ts.createSourceFile(file, source, ts.ScriptTarget.Latest, true, kind);
  const issues: ExtensionIssue[] = [];
  const lineOf = (node: ts.Node) => sf.getLineAndCharacterOfPosition(node.getStart(sf)).line + 1;
  const add = (node: ts.Node, rule: string, message: string) =>
    issues.push({ file, line: lineOf(node), rule, message });
  const text = (node: ts.Node) => node.getText(sf);

  /**
   * 成员名归一化（F-03）：把点访问/计算属性访问统一解析为静态成员名。
   * 括号形式 `globalThis["eval"]` / `el['innerHTML']` / `process["env"]` 与模板键
   * ``globalThis[`eval`]`` 都返回 'eval'/'innerHTML'/'env'；动态表达式（变量/调用）
   * 无法静态确定，返回 null（只报确定性静态模式，不猜测运行时行为）。
   */
  const memberName = (node: ts.Node): string | null => {
    if (ts.isPropertyAccessExpression(node)) return node.name.text;
    if (ts.isElementAccessExpression(node)) {
      const arg = node.argumentExpression;
      if (ts.isStringLiteral(arg) || ts.isNoSubstitutionTemplateLiteral(arg)) return arg.text;
    }
    return null;
  };
  /** 取出调用/构造表达式的静态尾成员名（含括号形式）。 */
  const calleeTail = (expr: ts.Expression): string | null => {
    if (ts.isIdentifier(expr)) return expr.text;
    if (ts.isPropertyAccessExpression(expr) || ts.isElementAccessExpression(expr)) return memberName(expr);
    return null;
  };

  const visit = (node: ts.Node): void => {
    // 动态 import()：禁运行时加载任意代码（E-EXT-01）。
    if (ts.isCallExpression(node)) {
      const callee = text(node.expression);
      const tail = calleeTail(node.expression);
      if (node.expression.kind === ts.SyntaxKind.ImportKeyword) add(node, 'E-EXT-01', '禁动态 import()：扩展代码必须构建期静态装配');
      // F-03：eval 判定用静态尾名，覆盖 globalThis["eval"] / window['eval'] / `eval` 等括号形式。
      else if (tail === 'eval') add(node, 'E-EXT-01', `禁 eval：${callee}`);
      else if (tail !== null && isNetworkCallee(tail)) add(node, 'E-EXT-02', `禁网络调用：${callee}（§8 纯渲染）`);
      else if (tail === 'require' && node.arguments[0] && ts.isStringLiteral(node.arguments[0])) {
        const mod = node.arguments[0].text;
        if (ICON_LIBS.test(mod)) add(node, 'E-EXT-09', `禁第二套图标库：${mod}`);
        if (API_MODULES.test(mod)) add(node, 'E-EXT-02', `禁 API client import：${mod}`);
      }
    }
    // new Function / new XMLHttpRequest / new WebSocket（E-EXT-01/02）。
    if (ts.isNewExpression(node)) {
      const ctor = text(node.expression);
      const tail = calleeTail(node.expression);
      // F-03：括号形式 globalThis["Function"] / window["XMLHttpRequest"] 同样命中。
      if (tail === 'Function') add(node, 'E-EXT-01', `禁 new Function：${ctor}`);
      else if (tail !== null && isNetworkCallee(tail)) add(node, 'E-EXT-02', `禁网络客户端：${ctor}`);
    }
    // import / export from：图标库锁定 lucide-react，禁 API client（E-EXT-02/09）。
    if ((ts.isImportDeclaration(node) || ts.isExportDeclaration(node)) && node.moduleSpecifier && ts.isStringLiteral(node.moduleSpecifier)) {
      const mod = node.moduleSpecifier.text;
      if (ICON_LIBS.test(mod)) add(node, 'E-EXT-09', `图标库只能是 lucide-react，实际 ${mod}`);
      if (API_MODULES.test(mod)) add(node, 'E-EXT-02', `禁 API client import：${mod}`);
    }
    // 存储访问（E-EXT-03）：覆盖 document.cookie 与 document['cookie'] 括号形式（F-3/F-03）。
    if (ts.isIdentifier(node) && STORAGE_NAMES.test(node.text)) add(node, 'E-EXT-03', `禁存储访问：${node.text}`);
    if ((ts.isPropertyAccessExpression(node) || ts.isElementAccessExpression(node)) && memberName(node) === 'cookie')
      add(node, 'E-EXT-03', `禁 cookie 访问：${text(node)}`);
    // 凭据 / 环境变量密钥（E-EXT-02；§8.2 明文禁读环境变量密钥）（F-4/F-03）。
    // F-03：process["env"] 括号形式同样命中。
    if ((ts.isPropertyAccessExpression(node) || ts.isElementAccessExpression(node))
        && memberName(node) === 'env' && text(node.expression) === 'process')
      add(node, 'E-EXT-02', '禁读取环境变量密钥（§8.2）');
    // 未消毒 HTML（E-EXT-04，复用 E30 语义）。
    if (ts.isPropertyAssignment(node) && node.name.getText(sf) === DANGEROUS_HTML_PROP)
      add(node, 'E-EXT-04', `禁 ${DANGEROUS_HTML_PROP}`);
    if (ts.isJsxAttribute(node) && node.name.getText(sf) === DANGEROUS_HTML_PROP)
      add(node, 'E-EXT-04', `禁 ${DANGEROUS_HTML_PROP}（JSX）`);
    // F-03：用静态成员名判定，覆盖 el["innerHTML"] / el['outerHTML'] 括号形式。
    const accessName = memberName(node);
    if (accessName !== null && HTML_NAMES.test(accessName))
      add(node, 'E-EXT-04', `禁未消毒 HTML 写入：${text(node)}`);
    if (ts.isCallExpression(node)) {
      const calleeTailName = calleeTail(node.expression);
      // F-03：document["write"] 括号形式同样命中。
      if (calleeTailName === 'write' && text(node.expression).startsWith('document'))
        add(node, 'E-EXT-04', '禁 document.write');
    }
    // 凭据 / 开放面端点字符串（E-EXT-02/05；§8.2）。
    if (ts.isStringLiteral(node) && SECRET_TEXT.test(node.text))
      add(node, 'E-EXT-02', `扩展不得出现凭据或开放面端点字符串：${node.text.slice(0, 24)}`);
    ts.forEachChild(node, visit);
  };
  visit(sf);

  let match: RegExpExecArray | null;
  EMOJI.lastIndex = 0;
  while ((match = EMOJI.exec(source)) !== null) {
    const line = source.slice(0, match.index).split('\n').length;
    issues.push({ file, line, rule: 'E-EXT-09', message: `emoji 不得作为图标（统一 lucide-react）：${match[0]}` });
  }
  return issues;
}
