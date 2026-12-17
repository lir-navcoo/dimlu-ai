import { ApiClient, ApiClientError, defaultApiClient } from './client';
import { clearAccessToken, setAccessToken, setAuthRole } from './auth-token';

/**
 * 认证端点装配（P2-SPEC-JWT §4.2 #16/#18）：登录与登出。
 * refresh 由 client.ts 的 401 单飞逻辑内部调用，不在此暴露。
 * 响应形状在 API 边界校验一次（runtime-defensive §二），内部调用信任类型。
 */

/** §4.2 #16 成功响应 data 形状（宽松读取，边界校验）。 */
interface LoginResponseData {
  accessToken: unknown;
  tokenType: unknown;
  expiresIn: unknown;
  user: unknown;
}

export interface AuthUser {
  id: string;
  username: string;
  tenantId: string;
}

export interface LoginInput {
  username: string;
  password: string;
}

/** 登录成功：access token 只进内存（§6.1），绝不落 localStorage。 */
export async function login(
  client: ApiClient = defaultApiClient,
  input: LoginInput,
): Promise<AuthUser> {
  const result = await client.request<LoginResponseData>('/auth/login', {
    method: 'POST',
    body: { username: input.username, password: input.password },
  });
  const data = result.data;
  const token = data.accessToken;
  const user = data.user;
  const validUser =
    !!user && typeof user === 'object' && !Array.isArray(user) &&
    typeof (user as Record<string, unknown>)['username'] === 'string';
  if (typeof token !== 'string' || !token || !validUser) {
    throw new ApiClientError(
      'INTERNAL_ERROR',
      result.status,
      '登录响应格式无效',
      result.requestId,
      null,
      'malformed',
    );
  }
  const record = user as Record<string, unknown>;
  setAccessToken(token); // 同时复位会话过期跳转守卫；role claim 随 token 解析生效
  setAuthRole(record['role']); // §6.2/AC-RBAC-29：响应 user.role 为权威源（与 claim 同值），覆盖 claim 解析
  return {
    id: typeof record['id'] === 'string' ? record['id'] : '',
    username: record['username'] as string,
    tenantId: typeof record['tenantId'] === 'string' ? record['tenantId'] : '',
  };
}

/** 登出（§4.2 #18 幂等）：吊销 refresh cookie 并清内存 access；网络失败也保证本地凭证清除。 */
export async function logout(client: ApiClient = defaultApiClient): Promise<void> {
  try {
    await client.request('/auth/logout', { method: 'POST' });
  } finally {
    clearAccessToken();
  }
}
