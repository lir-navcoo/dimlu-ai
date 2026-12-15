// P3 Node 编译服务——无状态 HTTP 服务（P3-SPEC §5）。
// 端点：POST /internal/compile、GET /internal/compile/health。
// 约束：内网 9100（compose 网络，Nginx 不暴露）、请求体 ≤2MB（超限 413）、
//       内部 deadline 2.5s（超限 500 {ok:false,error:"timeout"}）、零 env、零持久化。
import { createServer, type IncomingMessage, type Server, type ServerResponse } from 'node:http';
import {
  COMPILER_VERSION,
  compileDocument,
  IR_FORMAT,
  translateFlows,
  type Diagnostic,
  type TranslatedFlow,
} from './compile.ts';

export type FlowTranslator = (document: unknown) => {
  diagnostics: Diagnostic[];
  flows: TranslatedFlow[];
};

/** 请求体上限：2MB（P3-SPEC §5.2，P1 §0.3 草稿 <1MB 的 2 倍余量；超限显式失败不截断）。 */
export const MAX_BODY_BYTES = 2 * 1024 * 1024;
/** node 内部处理 deadline：2.5s（§7.1，必须小于 Java 读取超时 3s）。 */
export const DEADLINE_MS = 2500;

export interface CompilerServerOptions {
  /** 编译函数（默认语义权威装配；测试可注入以驱动超时路径）。 */
  compile?: (document: unknown) => Diagnostic[];
  /** 流程翻译函数（默认 translateFlows；测试可注入）。 */
  translateFlows?: FlowTranslator;
  /** 内部 deadline 毫秒数（测试可注入）。 */
  deadlineMs?: number;
}

const INTERNAL_COMPILE_PATH = '/internal/compile';
const INTERNAL_FLOW_TRANSLATE_PATH = '/internal/flows/translate';
const HEALTH_PATH = '/internal/compile/health';

function sendJson(res: ServerResponse, status: number, payload: unknown): void {
  const body = JSON.stringify(payload);
  res.writeHead(status, {
    'Content-Type': 'application/json; charset=utf-8',
    'Content-Length': Buffer.byteLength(body),
  });
  res.end(body);
}

function errorPayload(error: string): { ok: false; error: string } {
  return { ok: false, error };
}

function readBody(req: IncomingMessage): Promise<Buffer | null> {
  return new Promise((resolve) => {
    const declared = Number(req.headers['content-length']);
    if (Number.isFinite(declared) && declared > MAX_BODY_BYTES) {
      resolve(null); // 413：声明超限，一个字节都不读
      req.resume();
      return;
    }
    const chunks: Buffer[] = [];
    let total = 0;
    let over = false;
    req.on('data', (chunk: Buffer) => {
      if (over) return;
      total += chunk.length;
      if (total > MAX_BODY_BYTES) {
        over = true;
        req.resume();
        resolve(null);
        return;
      }
      chunks.push(chunk);
    });
    req.on('end', () => {
      if (!over) resolve(Buffer.concat(chunks));
    });
    req.on('error', () => resolve(null));
  });
}

async function handle(
  req: IncomingMessage,
  res: ServerResponse,
  options: Required<Pick<CompilerServerOptions, 'deadlineMs' | 'compile' | 'translateFlows'>>,
): Promise<void> {
  const { method } = req;
  const url = (req.url ?? '').split('?')[0];

  if (url === HEALTH_PATH) {
    if (method !== 'GET') {
      res.setHeader('Allow', 'GET');
      sendJson(res, 405, errorPayload('method_not_allowed'));
      return;
    }
    // 编排健康检查（§5.3）：不真编译，避免高峰期 CPU 密集任务被误判（§9 已知坑 6）。
    sendJson(res, 200, { status: 'ok', compilerVersion: COMPILER_VERSION });
    return;
  }

  if (url === INTERNAL_COMPILE_PATH || url === INTERNAL_FLOW_TRANSLATE_PATH) {
    if (method !== 'POST') {
      res.setHeader('Allow', 'POST');
      sendJson(res, 405, errorPayload('method_not_allowed'));
      return;
    }
    const body = await readBody(req);
    if (body === null) {
      sendJson(res, 413, errorPayload('payload_too_large'));
      return;
    }
    let parsed: unknown;
    try {
      parsed = JSON.parse(body.toString('utf8'));
    } catch {
      sendJson(res, 400, errorPayload('bad_request'));
      return;
    }
    // 请求形状（§5.2）：必须是 {"document": <object>}；document 缺失或非对象 → 400。
    // document 本身的结构/语义问题不是请求形状非法，交给语义权威产出 diagnostics。
    const document =
      parsed !== null && typeof parsed === 'object' && !Array.isArray(parsed)
        ? (parsed as Record<string, unknown>).document
        : undefined;
    if (
      document === undefined ||
      document === null ||
      typeof document !== 'object' ||
      Array.isArray(document)
    ) {
      sendJson(res, 400, errorPayload('bad_request'));
      return;
    }
    const startedAt = performance.now();
    let diagnostics: Diagnostic[];
    try {
      if (url === INTERNAL_FLOW_TRANSLATE_PATH) {
        // C3 流程翻译端点（P4-SPEC-ORCHESTRATION §5.2/§6.2）：校验 + 确定性翻译 + bpmnHash。
        // ok == diagnostics 为空；diagnostics 非空时不产出翻译（冻结链语义：校验不过不发布）。
        const result = options.translateFlows(document);
        if (performance.now() - startedAt > options.deadlineMs) {
          sendJson(res, 500, errorPayload('timeout'));
          return;
        }
        sendJson(res, 200, {
          ok: result.diagnostics.length === 0,
          compilerVersion: COMPILER_VERSION,
          diagnostics: result.diagnostics,
          flows: result.flows,
        });
        return;
      }
      diagnostics = options.compile(document);
    } catch {
      // 内部异常 → 500，不回显堆栈（§5.2；Java 侧映射为 COMPILE_GATE_UNAVAILABLE）。
      sendJson(res, 500, errorPayload('internal'));
      return;
    }
    // deadline 2.5s（§7.1）：编译为同步 CPU 短任务，无法抢占，超限以结构化超时错误应答；
    // Java 读取超时 3s 是外层兜底，保证 Java 先收到完整响应而不是读到半截。
    if (performance.now() - startedAt > options.deadlineMs) {
      sendJson(res, 500, errorPayload('timeout'));
      return;
    }
    // 成功响应（§5.2）：ok == (diagnostics 为空)；非空诊断不是 HTTP 错误。
    // 契约红线：本响应不含任何 hash/digest/ir 字段（canonical 仍 Java 唯一实现）。
    sendJson(res, 200, {
      ok: diagnostics.length === 0,
      irFormat: IR_FORMAT,
      compilerVersion: COMPILER_VERSION,
      diagnostics,
    });
    return;
  }

  sendJson(res, 404, errorPayload('not_found'));
}

/** 组装服务实例（测试注入临时端口，不占 env 名；生产监听 0.0.0.0:9100）。 */
export function createCompilerServer(options: CompilerServerOptions = {}): Server {
  const deadlineMs = options.deadlineMs ?? DEADLINE_MS;
  const compile = options.compile ?? compileDocument;
  const translateFlowsForDocument = options.translateFlows ?? translateFlows;
  return createServer((req, res) => {
    void handle(req, res, { deadlineMs, compile, translateFlows: translateFlowsForDocument }).catch(() => {
      if (!res.headersSent) sendJson(res, 500, errorPayload('internal'));
      else res.destroy();
    });
  });
}

export function main(): void {
  const server = createCompilerServer();
  // 内网端口 9100；compose 网络可达，Nginx 不暴露、不发布宿主机（§5.1 / AC-13）。
  server.listen(9100, '0.0.0.0', () => {
    const address = server.address();
    const port = typeof address === 'object' && address ? address.port : 9100;
    process.stdout.write(
      `${JSON.stringify({ status: 'listening', compilerVersion: COMPILER_VERSION, port })}\n`,
    );
  });
}
