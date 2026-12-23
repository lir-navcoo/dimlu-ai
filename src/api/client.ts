import {
  clearAccessToken,
  getAccessToken,
  notifyForbidden,
  redirectToLogin,
  rememberReturnTo,
  setAccessToken,
  setAuthRole,
  unauthenticatedReason,
} from './auth-token';

/**
 * 统一 API client（P1-SPEC §4.1）：响应包装 {code,data,message,requestId} 解析、
 * 错误码归一化、requestId 透传、外部调用超时（E11）。
 * 网络响应在边界处校验一次（runtime-defensive §二），内部调用直接信任类型。
 * 认证（P2-SPEC-JWT §6.2）：Bearer 注入 + 401 单飞刷新重放，UNAUTHENTICATED 为契约新增错误码。
 * 授权（P4-SPEC-RBAC §6.3）：FORBIDDEN(403) 统一兜底回调，不重试、不跳登录、不清数据。
 */
export const API_ERROR_CODES = [
  'VALIDATION_FAILED',
  'REVISION_CONFLICT',
  'NOT_FOUND',
  'STORAGE_UNSUPPORTED',
  'INTERNAL_ERROR',
  'UNAUTHENTICATED',
  'FORBIDDEN',
  // P4-SPEC-DATA §4.4：数据模型/查询声明非法（422，data={issues}）；C6 console 消费 #27 就地标注。
  'DATA_QUERY_INVALID',
  // P1-SPEC §4.4：限流超限（429，data={limit,resetAt,scope}）；console #28 手动触发消费。
  'RATE_LIMITED',
  // P4-SPEC-CONSOLE §4.3 #43：导出行数超上限（422，data={limit,total}），预检拒绝不流半截。
  'EXPORT_LIMIT_EXCEEDED',
] as const;

export type ApiErrorCode = (typeof API_ERROR_CODES)[number];
export type HttpMethod = 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE';
export type ApiFailureKind = 'api' | 'network' | 'timeout' | 'malformed';

function isApiErrorCode(value: unknown): value is ApiErrorCode {
  return typeof value === 'string' && (API_ERROR_CODES as readonly string[]).includes(value);
}

export class ApiClientError extends Error {
  readonly code: ApiErrorCode;
  readonly httpStatus: number;
  readonly requestId: string;
  readonly details: unknown;
  readonly kind: ApiFailureKind;
  constructor(
    code: ApiErrorCode,
    httpStatus: number,
    message: string,
    requestId: string,
    details: unknown = null,
    kind: ApiFailureKind = 'api',
  ) {
    super(message);
    this.name = 'ApiClientError';
    this.code = code;
    this.httpStatus = httpStatus;
    this.requestId = requestId;
    this.details = details;
    this.kind = kind;
  }
}

type SuccessEnvelope<T> = { code: 0; data: T; message: string; requestId: string };
type ErrorEnvelope = { code: ApiErrorCode; data: unknown; message: string; requestId: string };
type Envelope<T> = SuccessEnvelope<T> | ErrorEnvelope;

export interface ApiClientOptions {
  baseUrl?: string;
  fetch?: typeof fetch;
  /** 单次请求超时（毫秒），默认 8000，落在 §4.1 写操作预算内。 */
  timeoutMs?: number;
  /** 会话失效（刷新失败/revoked_session）回调，默认跳 /login；测试可注入。 */
  onSessionExpired?: () => void;
  /** 403 FORBIDDEN 统一兜底回调（§6.3 data.permission），默认记入全局提示；测试可注入。 */
  onForbidden?: (permission: string | null) => void;
}

export interface RequestOptions {
  method?: HttpMethod;
  body?: unknown;
  headers?: Record<string, string>;
  timeoutMs?: number;
  signal?: AbortSignal;
  /** 调用方已有的 requestId，透传并作为响应兜底。 */
  requestId?: string;
  /** 内部保留：401 单飞刷新与重放至多一次；业务调用不得设置。 */
  skipAuthRetry?: boolean;
  /** 内部保留：非 JSON 原始响应（如流式 CSV 下载），复用 401/403/超时契约；业务调用不得设置。 */
  rawResponse?: boolean;
}

export interface ApiResult<T> {
  data: T;
  requestId: string;
  etag: string | null;
  status: number;
}

function newRequestId(): string {
  const random = globalThis.crypto?.randomUUID?.();
  if (random) return random;
  return `req-${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 10)}`;
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return !!value && typeof value === 'object' && !Array.isArray(value);
}

/** 校验响应体形状；不合法则归一化成 malformed 错误，不让调用方猜。 */
function parseEnvelope<T>(value: unknown, requestId: string, status: number): Envelope<T> {
  if (!isRecord(value) || !('code' in value) || typeof value['message'] !== 'string') {
    throw new ApiClientError(
      'INTERNAL_ERROR',
      status,
      'API 响应格式无效',
      requestId,
      null,
      'malformed',
    );
  }
  const code = value['code'];
  if (code !== 0 && !isApiErrorCode(code)) {
    throw new ApiClientError(
      'INTERNAL_ERROR',
      status,
      'API 响应错误码无法识别',
      requestId,
      null,
      'malformed',
    );
  }
  const responseId = typeof value['requestId'] === 'string' ? value['requestId'] : requestId;
  if (code === 0) {
    return {
      code: 0,
      data: value['data'] as T,
      message: value['message'],
      requestId: responseId,
    };
  }
  return {
    code,
    data: value['data'],
    message: value['message'],
    requestId: responseId,
  };
}

export class ApiClient {
  private readonly baseUrl: string;
  private readonly fetchImpl: typeof fetch;
  private readonly defaultTimeoutMs: number;
  private readonly onSessionExpired: () => void;
  private readonly onForbidden: (permission: string | null) => void;
  /** 单飞刷新锁（§6.2）：并发 401 只发一次 refresh，其余等待复用结果。 */
  private refreshInFlight: Promise<boolean> | null = null;

  constructor(options: ApiClientOptions = {}) {
    this.baseUrl = (options.baseUrl ?? '/api/v1').replace(/\/$/, '');
    this.fetchImpl = options.fetch ?? ((input, init) => globalThis.fetch(input, init));
    this.defaultTimeoutMs = options.timeoutMs ?? 8000;
    this.onSessionExpired = options.onSessionExpired ?? redirectToLogin;
    this.onForbidden = options.onForbidden ?? notifyForbidden;
  }

  private url(path: string): string {
    if (!path.startsWith('/')) throw new Error('API 路径必须以 / 开头');
    return `${this.baseUrl}${path}`;
  }

  /** 请求入口：401 单飞刷新与至多一次重放在此收敛（P2-SPEC-JWT §6.2）。 */
  async request<T>(path: string, options: RequestOptions = {}): Promise<ApiResult<T>> {
    return this.requestOnce<T>(path, options);
  }

  /**
   * 非 JSON 原始响应入口（F-05）：流式 CSV 下载等非信封响应也走统一 client 的
   * Bearer 注入 / 401 单飞刷新重放 / 403 统一兜底 / 超时与 requestId 契约。
   * 仅在 response.ok 时返回原始 Response；非 2xx 仍按信封解析并抛 ApiClientError。
   */
  async requestRaw(path: string, options: RequestOptions = {}): Promise<Response> {
    const result = await this.requestOnce<Response>(path, { ...options, rawResponse: true });
    return result.data;
  }

  private async requestOnce<T>(path: string, options: RequestOptions = {}): Promise<ApiResult<T>> {
    const requestId = options.requestId ?? newRequestId();
    const method = options.method ?? 'GET';
    const timeoutMs = options.timeoutMs ?? this.defaultTimeoutMs;
    const controller = new AbortController();
    let timedOut = false;
    const timer = setTimeout(() => {
      timedOut = true;
      controller.abort();
    }, timeoutMs);
    const abortFromCaller = () => controller.abort();
    options.signal?.addEventListener('abort', abortFromCaller, { once: true });

    const headers: Record<string, string> = {
      Accept: 'application/json',
      'X-Request-Id': requestId,
      ...options.headers,
    };
    const accessToken = getAccessToken(); // §6.2：token 存在时注入 Bearer，否则不注入（env 模式零影响）
    if (accessToken && !('Authorization' in headers)) headers['Authorization'] = `Bearer ${accessToken}`;
    const hasBody = options.body !== undefined && options.body !== null;
    if (hasBody && !('Content-Type' in headers)) headers['Content-Type'] = 'application/json';

    try {
      const response = await this.fetchImpl(this.url(path), {
        method,
        headers,
        body: hasBody ? JSON.stringify(options.body) : undefined,
        signal: controller.signal,
      });
      if (options.rawResponse && response.ok) {
        return {
          data: response as unknown as T,
          requestId,
          etag: response.headers?.get?.('etag') ?? null,
          status: response.status,
        };
      }
      let payload: unknown;
      try {
        payload = await response.json();
      } catch {
        throw new ApiClientError(
          'INTERNAL_ERROR',
          response.status,
          'API 响应不是合法 JSON',
          requestId,
          null,
          'malformed',
        );
      }
      const envelope = parseEnvelope<T>(payload, requestId, response.status);
      if (envelope.code !== 0) {
        throw new ApiClientError(
          envelope.code,
          response.status,
          envelope.message,
          envelope.requestId,
          envelope.data,
          'api',
        );
      }
      return {
        data: envelope.data,
        requestId: envelope.requestId,
        etag: response.headers?.get?.('etag') ?? null,
        status: response.status,
      };
    } catch (error) {
      if (error instanceof ApiClientError) {
        this.maybeNotifyForbidden(path, error);
        const retried = await this.maybeRetryUnauthenticated<T>(path, options, error);
        if (retried !== null) return retried;
        throw error;
      }
      if (timedOut)
        throw new ApiClientError(
          'INTERNAL_ERROR',
          0,
          `API 请求超时（${timeoutMs}ms）`,
          requestId,
          null,
          'timeout',
        );
      throw new ApiClientError(
        'INTERNAL_ERROR',
        0,
        error instanceof Error ? error.message : '网络请求失败',
        requestId,
        null,
        'network',
      );
    } finally {
      clearTimeout(timer);
      options.signal?.removeEventListener('abort', abortFromCaller);
    }
  }

  /**
   * 403 FORBIDDEN 统一兜底（§6.3/§8.3）：提示无权限并刷新 role 订阅，不跳登录、不清数据、
   * 不重试。auth/** 自身的 403（bad_credentials 类）不进入业务兜底。
   */
  private maybeNotifyForbidden(path: string, error: ApiClientError): void {
    if (error.code !== 'FORBIDDEN' || error.httpStatus !== 403 || path.startsWith('/auth/')) return;
    const data = error.details;
    const permission =
      !!data && typeof data === 'object' && !Array.isArray(data)
        ? (data as Record<string, unknown>)['permission']
        : null;
    this.onForbidden(typeof permission === 'string' && permission ? permission : null);
  }

  /**
   * 401 单飞刷新与重放（§6.2）：reason ∈ {missing,invalid,expired} → 刷新后重放至多一次；
   * revoked_session 直接失效跳登录；bad_credentials 是登录失败；不适用返回 null 交回原错误。
   */
  private async maybeRetryUnauthenticated<T>(
    path: string, options: RequestOptions, error: ApiClientError,
  ): Promise<ApiResult<T> | null> {
    if (options.skipAuthRetry) return null;
    if (error.code !== 'UNAUTHENTICATED' || error.httpStatus !== 401) return null;
    if (path.startsWith('/auth/')) return null; // 登录/刷新/登出自身不触发刷新，防递归
    const reason = unauthenticatedReason(error.details);
    if (reason === 'revoked_session') { this.expireSession(); return null; }
    if (reason !== 'missing_token' && reason !== 'invalid_token' && reason !== 'expired_token') return null;
    const refreshed = await this.ensureRefreshed();
    if (!refreshed) throw error; // 刷新失败已清凭证并跳登录
    return this.requestOnce<T>(path, { ...options, skipAuthRetry: true });
  }

  /** 单飞刷新：并发 401 共享同一次 POST /auth/refresh；成功写新 token 与 role，失败清凭证跳登录。 */
  private ensureRefreshed(): Promise<boolean> {
    this.refreshInFlight ??= this.requestOnce<{ accessToken: unknown; role?: unknown }>('/auth/refresh', { method: 'POST', skipAuthRetry: true })
      .then((result) => {
        const token = result.data?.accessToken;
        if (typeof token !== 'string' || !token) throw new Error('刷新响应缺少 accessToken');
        setAccessToken(token); // §6.1：role claim 随 token 更新
        setAuthRole(result.data?.role); // §6.2：refresh 响应 role 字段为权威源，缺省时沿用 claim
        return true;
      })
      .catch(() => {
        this.expireSession(); // 内部先清内存 access，再记回跳地址并跳登录
        return false;
      })
      .finally(() => { this.refreshInFlight = null; });
    return this.refreshInFlight;
  }

  private expireSession(): void {
    clearAccessToken();
    rememberReturnTo(); // 写入时机 = 跳登录前（§6.3）
    this.onSessionExpired();
  }
}

/** 默认 client；测试可注入 fetch/timeout 构造新实例。 */
export const defaultApiClient = new ApiClient();

/** 从 ETag `"v3"` 解析出 draft 版本号；宽松处理以便服务端格式微调。 */
export function versionFromETag(etag: string | null): number | null {
  if (!etag) return null;
  const match = etag.trim().match(/^"?v?(\d+)"?$/);
  return match ? Number(match[1]) : null;
}
