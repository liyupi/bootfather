import axios, { AxiosHeaders, type AxiosInstance, type AxiosRequestConfig } from 'axios';
import { ElMessage } from 'element-plus';
import { i18n } from '@/i18n';

/**
 * 后端 OpenAPI 3.1 统一标准响应封装类型。
 */
export interface ApiResponse<T> {
  code: string;
  message: string;
  data: T;
  traceId?: string;
  timestamp?: string;
}

/**
 * 统一分页结果契约。
 */
export interface PageResult<T> {
  items: T[];
  total: number;
  page: number;
  pageSize: number;
  totalPages: number;
}

export class ApiClientError extends Error {
  readonly code: string;
  readonly traceId?: string;

  constructor(code: string, message: string, traceId?: string) {
    super(message);
    this.name = 'ApiClientError';
    this.code = code;
    this.traceId = traceId;
  }
}

declare module 'axios' {
  export interface AxiosRequestConfig {
    /** 内部标记：跳过自动令牌刷新（供 `/auth/refresh` 自身防递归使用） */
    _skipAuthRefresh?: boolean;
    /** 内部标记：标记当前请求已在 401 刷新后重试过，避免死循环 */
    _retriedAfterRefresh?: boolean;
    /** 内部标记：会话启动水合探针在 401 时交由调用方（router/hydrate）统一处理重定向 */
    _skipUnauthorizedRedirect?: boolean;
  }
}

const TOKEN_STORAGE_KEY = 'bf_access_token';
const TOKEN_EXPIRES_AT_KEY = 'bf_token_expires_at';
const TENANT_STORAGE_KEY = 'bf_tenant_id';

let unauthorizedHandler: (() => void) | null = null;
let tokenRefreshHandler: (() => Promise<string | null>) | null = null;
let inflightRefresh: Promise<string | null> | null = null;
// 并发 401 去重时间窗（毫秒），避免同一页面多个并发接口同时弹出重复错误提示与重复登出跳转
const UNAUTHORIZED_DEDUP_WINDOW_MS = 2500;
let lastUnauthorizedAt = 0;

/**
 * 注册全局 401 未认证回调（用于被踢下线或令牌过期时同步清理 Pinia 状态并跳转登录页）。
 */
export function registerUnauthorizedHandler(handler: () => void): void {
  unauthorizedHandler = handler;
}

/**
 * 注册全局单飞会话续期处理器（对接 `POST /api/v1/auth/refresh`）。
 */
export function registerTokenRefreshHandler(handler: () => Promise<string | null>): void {
  tokenRefreshHandler = handler;
}

/**
 * 记录令牌预期到期时间戳（仅对正数 TTL 生效，兼容 Sa-Token `-1` 永不过期语义）。
 */
export function setTokenExpiry(expiresInSeconds?: number | null): void {
  if (typeof expiresInSeconds === 'number' && Number.isFinite(expiresInSeconds) && expiresInSeconds > 0) {
    localStorage.setItem(TOKEN_EXPIRES_AT_KEY, String(Date.now() + expiresInSeconds * 1000));
  } else {
    localStorage.removeItem(TOKEN_EXPIRES_AT_KEY);
  }
}

/**
 * 判断当前令牌是否处于临近过期窗口，用于发起无感主动续期。
 */
export function isTokenNearExpiry(bufferSeconds = 120): boolean {
  const raw = localStorage.getItem(TOKEN_EXPIRES_AT_KEY);
  if (!raw) {
    return false;
  }
  const expiresAt = Number(raw);
  if (!Number.isFinite(expiresAt) || expiresAt <= 0) {
    return false;
  }
  return expiresAt - Date.now() <= bufferSeconds * 1000;
}

function isAuthExemptUrl(url?: string): boolean {
  if (!url) return false;
  return (
    url.includes('/auth/login') ||
    url.includes('/auth/refresh') ||
    url.includes('/auth/logout') ||
    url.includes('/auth/captcha') ||
    url.includes('/public/')
  );
}

/**
 * 单飞合并并发续期请求，避免多请求同时到期或同时命中 401 触发续期风暴。
 */
async function executeSingleFlightRefresh(): Promise<string | null> {
  if (!tokenRefreshHandler) {
    return null;
  }
  if (inflightRefresh) {
    return inflightRefresh;
  }
  const task = (async () => {
    try {
      const nextToken = await tokenRefreshHandler!();
      return nextToken && nextToken.trim() ? nextToken.trim() : null;
    } catch {
      return null;
    } finally {
      inflightRefresh = null;
    }
  })();
  inflightRefresh = task;
  return task;
}

/**
 * 对外导出的单飞令牌续期入口，供 SSE 流式请求（AI 对话、RAG、实时站内信）在 401 时复用。
 */
export function tryRefreshAccessToken(): Promise<string | null> {
  return executeSingleFlightRefresh();
}

/**
 * 统一触发未认证会话清理与登出回调（带时间窗防并发重复触发与重复 Toast）。
 *
 * @returns 若本次处于去重时间窗内已被抑制返回 false，首次触发返回 true
 */
export function notifyUnauthorizedSession(options?: {
  silent?: boolean;
  skipRedirect?: boolean;
  errorMessage?: string;
}): boolean {
  setStoredToken(null);
  if (options?.skipRedirect) {
    return false;
  }
  const now = Date.now();
  if (now - lastUnauthorizedAt < UNAUTHORIZED_DEDUP_WINDOW_MS) {
    return false;
  }
  lastUnauthorizedAt = now;
  if (!options?.silent && options?.errorMessage) {
    ElMessage.error(options.errorMessage);
  }
  unauthorizedHandler?.();
  return true;
}

/**
 * 安全写入 Axios 请求头，兼容 Axios v1 `AxiosHeaders` 实例与普通键值对象，避免对象展开丢失头部方法。
 */
function setRequestHeader(config: AxiosRequestConfig, name: string, value: string): void {
  if (config.headers instanceof AxiosHeaders) {
    config.headers.set(name, value);
    return;
  }
  const headerLike = config.headers as unknown as { set?: (k: string, v: string) => void } | undefined;
  if (headerLike && typeof headerLike.set === 'function') {
    headerLike.set(name, value);
  } else {
    config.headers = {
      ...(config.headers as Record<string, string> | undefined),
      [name]: value,
    };
  }
}

export function getStoredToken(): string | null {
  const raw = localStorage.getItem(TOKEN_STORAGE_KEY);
  if (!raw) {
    return null;
  }
  const trimmed = raw.trim();
  if (!trimmed || trimmed === 'null' || trimmed === 'undefined') {
    localStorage.removeItem(TOKEN_STORAGE_KEY);
    return null;
  }
  return trimmed;
}

export function setStoredToken(token: string | null): void {
  if (token) {
    localStorage.setItem(TOKEN_STORAGE_KEY, token);
    lastUnauthorizedAt = 0;
  } else {
    localStorage.removeItem(TOKEN_STORAGE_KEY);
    localStorage.removeItem(TOKEN_EXPIRES_AT_KEY);
  }
}

export function getStoredTenantId(): string {
  return localStorage.getItem(TENANT_STORAGE_KEY) || '0';
}

export function setStoredTenantId(tenantId: string): void {
  localStorage.setItem(TENANT_STORAGE_KEY, tenantId);
}

const client: AxiosInstance = axios.create({
  baseURL: import.meta.env.VITE_API_BASE_URL || '/api/v1',
  timeout: 30000,
});

client.interceptors.request.use(async (config) => {
  const existingToken = getStoredToken();
  if (
    existingToken &&
    !config._skipAuthRefresh &&
    !isAuthExemptUrl(config.url) &&
    isTokenNearExpiry(120) &&
    tokenRefreshHandler
  ) {
    const refreshed = await executeSingleFlightRefresh();
    if (!refreshed) {
      config._skipAuthRefresh = true;
    }
  }
  const token = getStoredToken();
  if (token) {
    config.headers.Authorization = `Bearer ${token}`;
  }
  config.headers['X-Tenant-Id'] = getStoredTenantId();
  return config;
});

/**
 * 二进制文件下载响应封装（保留服务端 Content-Disposition 解析出的建议文件名）。
 */
export interface DownloadResult {
  blob: Blob;
  filename?: string;
  contentType?: string;
}

/**
 * 从 HTTP `Content-Disposition` 响应头提取下载文件名，优先兼容 RFC 5987 UTF-8 编码格式。
 */
export function extractFilenameFromDisposition(header?: string | null): string | undefined {
  if (!header) {
    return undefined;
  }
  const utf8Match = /filename\*\s*=\s*UTF-8''([^;\r\n]+)/i.exec(header);
  if (utf8Match?.[1]) {
    try {
      return decodeURIComponent(utf8Match[1].trim().replace(/^["']|["']$/g, ''));
    } catch {
      return utf8Match[1].trim();
    }
  }
  const plainMatch = /filename\s*=\s*"?([^";\r\n]+)"?/i.exec(header);
  if (plainMatch?.[1]) {
    try {
      return decodeURIComponent(plainMatch[1].trim());
    } catch {
      return plainMatch[1].trim();
    }
  }
  return undefined;
}

/**
 * 触发浏览器下载内存 Blob，并在派发后及时释放 ObjectURL 防止内存泄漏。
 */
export function triggerBrowserDownload(blob: Blob, filename: string): void {
  const url = URL.createObjectURL(blob);
  const anchor = document.createElement('a');
  anchor.href = url;
  anchor.download = filename;
  anchor.style.display = 'none';
  document.body.appendChild(anchor);
  anchor.click();
  document.body.removeChild(anchor);
  window.setTimeout(() => URL.revokeObjectURL(url), 1000);
}

client.interceptors.response.use(
  (response) => {
    const payload = response.data as ApiResponse<unknown>;
    if (payload && typeof payload === 'object' && 'code' in payload) {
      if (payload.code !== '0') {
        const msg = payload.message || String(i18n.global.t('common.requestFailed'));
        const isSilent = Boolean(response.config?.headers?.['X-Silent-Error']);
        if (!isSilent) {
          ElMessage.error(payload.traceId ? `${msg} (${payload.traceId})` : msg);
        }
        return Promise.reject(new ApiClientError(payload.code, msg, payload.traceId));
      }
      return response;
    }
    return response;
  },
  async (error) => {
    let payload = error.response?.data as ApiResponse<unknown> | Blob | undefined;
    // 下载接口指定 responseType=blob 时，后端报错仍会返回 JSON 字节流，需还原为结构化错误体
    if (payload instanceof Blob && payload.type.includes('json')) {
      try {
        payload = JSON.parse(await payload.text()) as ApiResponse<unknown>;
      } catch {
        payload = undefined;
      }
    }
    const apiPayload = payload && !(payload instanceof Blob) ? payload : undefined;
    const msg =
      apiPayload?.message || error.message || String(i18n.global.t('common.networkError'));
    const isSilent = Boolean(error.config?.headers?.['X-Silent-Error']);
    const originalConfig = error.config as AxiosRequestConfig | undefined;
    // 排除认证豁免端点（/auth/login 账号密码错应走常规报错且不进 2.5s 401 去重窗；/auth/refresh 静默失败不消费去重窗）
    if (error.response?.status === 401 && !isAuthExemptUrl(originalConfig?.url)) {
      const canAttemptRefresh = Boolean(
        originalConfig &&
          !originalConfig._skipAuthRefresh &&
          !originalConfig._retriedAfterRefresh &&
          getStoredToken() &&
          tokenRefreshHandler,
      );
      if (canAttemptRefresh && originalConfig) {
        const refreshedToken = await executeSingleFlightRefresh();
        if (refreshedToken) {
          originalConfig._retriedAfterRefresh = true;
          setRequestHeader(originalConfig, 'Authorization', `Bearer ${refreshedToken}`);
          return client.request(originalConfig);
        }
      }
      const isHydrateProbe = Boolean(originalConfig?._skipUnauthorizedRedirect);
      notifyUnauthorizedSession({
        silent: isSilent,
        skipRedirect: isHydrateProbe,
        errorMessage: apiPayload?.traceId ? `${msg} (${apiPayload.traceId})` : msg,
      });
      return Promise.reject(
        new ApiClientError(apiPayload?.code || 'UNAUTHORIZED', msg, apiPayload?.traceId),
      );
    }
    if (!isSilent) {
      ElMessage.error(apiPayload?.traceId ? `${msg} (${apiPayload.traceId})` : msg);
    }
    return Promise.reject(
      new ApiClientError(apiPayload?.code || 'NETWORK_ERROR', msg, apiPayload?.traceId),
    );
  },
);

export const http = {
  async get<T>(url: string, config?: AxiosRequestConfig): Promise<T> {
    const res = await client.get<ApiResponse<T>>(url, config);
    return res.data.data;
  },
  async post<T>(url: string, body?: unknown, config?: AxiosRequestConfig): Promise<T> {
    const res = await client.post<ApiResponse<T>>(url, body, config);
    return res.data.data;
  },
  async put<T>(url: string, body?: unknown, config?: AxiosRequestConfig): Promise<T> {
    const res = await client.put<ApiResponse<T>>(url, body, config);
    return res.data.data;
  },
  async delete<T>(url: string, config?: AxiosRequestConfig): Promise<T> {
    const res = await client.delete<ApiResponse<T>>(url, config);
    return res.data.data;
  },
  /**
   * 携带 Bearer Token 与 X-Tenant-Id 执行受鉴权二进制文件下载。
   */
  async download(url: string, config?: AxiosRequestConfig): Promise<DownloadResult> {
    const res = await client.get<Blob>(url, {
      ...config,
      responseType: 'blob',
    });
    const disposition =
      (res.headers['content-disposition'] as string | undefined) ||
      (res.headers['Content-Disposition'] as string | undefined);
    const contentType =
      (res.headers['content-type'] as string | undefined) || res.data?.type || undefined;
    return {
      blob: res.data,
      filename: extractFilenameFromDisposition(disposition),
      contentType,
    };
  },
};
