import {
  ApiClientError,
  getStoredTenantId,
  getStoredToken,
  http,
  isTokenNearExpiry,
  notifyUnauthorizedSession,
  tryRefreshAccessToken,
  type ApiResponse,
  type PageResult,
} from '@/utils/http';
import type {
  AiChatReply,
  AiChatRequest,
  AiCitationItem,
  AiConversation,
  AiEventLog,
  AiMessage,
  AiModelOption,
  AiProvider,
  AiProviderPayload,
  AiQuotaPolicy,
  AiQuotaPolicyPayload,
  AiStreamEvent,
  AiUsageSummary,
  CreateConversationPayload,
  DailyUsageTrendItem,
  EntityId,
  ProviderConnectivityResult,
} from '@/types/ai';

const API_BASE_URL = (import.meta.env.VITE_API_BASE_URL || '/api/v1').replace(/\/+$/, '');

export interface AiStreamHandlers {
  onDelta?: (delta: string) => void;
  onReasoning?: (reasoning: string) => void;
  onCitations?: (citations: AiCitationItem[]) => void;
  onBlocked?: (payload: { code?: string; message: string; content?: string }) => void;
  onDone?: (reply: AiChatReply) => void;
  onError?: (error: ApiClientError) => void;
}

/**
 * 解析单帧标准 SSE 报文，将其映射为强类型 `AiStreamEvent`。
 * 兼容 `event: delta` / `event:delta` 空白差异以及多行 `data:` 拼接。
 */
function parseSseFrame(rawFrame: string): AiStreamEvent | null {
  const lines = rawFrame.split('\n');
  let eventName = 'message';
  const dataLines: string[] = [];

  for (const line of lines) {
    if (!line || line.startsWith(':')) {
      continue;
    }
    const colonIdx = line.indexOf(':');
    const field = colonIdx === -1 ? line : line.slice(0, colonIdx);
    let value = colonIdx === -1 ? '' : line.slice(colonIdx + 1);
    if (value.startsWith(' ')) {
      value = value.slice(1);
    }
    if (field === 'event') {
      eventName = value.trim();
    } else if (field === 'data') {
      dataLines.push(value);
    }
  }

  if (dataLines.length === 0) {
    return null;
  }

  const rawData = dataLines.join('\n');

  if (eventName === 'delta') {
    try {
      const parsed = JSON.parse(rawData) as { delta?: string };
      return { type: 'delta', delta: typeof parsed.delta === 'string' ? parsed.delta : '' };
    } catch {
      return { type: 'delta', delta: rawData };
    }
  }

  if (eventName === 'reasoning') {
    try {
      const parsed = JSON.parse(rawData) as {
        reasoning?: string;
        delta?: string;
        content?: string;
        text?: string;
      };
      const chunk =
        typeof parsed.reasoning === 'string'
          ? parsed.reasoning
          : typeof parsed.delta === 'string'
            ? parsed.delta
            : typeof parsed.content === 'string'
              ? parsed.content
              : typeof parsed.text === 'string'
                ? parsed.text
                : '';
      return { type: 'reasoning', reasoning: chunk };
    } catch {
      return { type: 'reasoning', reasoning: rawData };
    }
  }

  if (eventName === 'citations') {
    try {
      const parsed = JSON.parse(rawData) as
        | AiCitationItem[]
        | { citations?: AiCitationItem[]; items?: AiCitationItem[] };
      const list = Array.isArray(parsed)
        ? parsed
        : Array.isArray(parsed?.citations)
          ? parsed.citations
          : Array.isArray(parsed?.items)
            ? parsed.items
            : [];
      return { type: 'citations', citations: list };
    } catch {
      return null;
    }
  }

  if (eventName === 'blocked') {
    try {
      const parsed = JSON.parse(rawData) as {
        code?: string;
        message?: string;
        reason?: string;
        content?: string;
        guardSummary?: string;
      };
      return {
        type: 'blocked',
        code: parsed.code || 'AI_GUARD_BLOCKED',
        message:
          parsed.message || parsed.reason || parsed.guardSummary || parsed.content || 'Blocked by AI guard',
        content: parsed.content,
      };
    } catch {
      return {
        type: 'blocked',
        code: 'AI_GUARD_BLOCKED',
        message: rawData || 'Blocked by AI guard',
      };
    }
  }

  if (eventName === 'done') {
    const reply = JSON.parse(rawData) as AiChatReply;
    return { type: 'done', reply };
  }

  if (eventName === 'error') {
    try {
      const parsed = JSON.parse(rawData) as { code?: string; message?: string };
      return {
        type: 'error',
        code: parsed.code || 'AI_STREAM_ERROR',
        message: parsed.message || 'AI stream failed',
      };
    } catch {
      return {
        type: 'error',
        code: 'AI_STREAM_ERROR',
        message: rawData || 'AI stream failed',
      };
    }
  }

  // 兜底兼容未声明 event 名的纯 data delta 帧
  try {
    const parsed = JSON.parse(rawData) as Partial<AiChatReply> & { delta?: string };
    if (typeof parsed.delta === 'string') {
      return { type: 'delta', delta: parsed.delta };
    }
    if (
      (typeof parsed.conversationId === 'number' || typeof parsed.conversationId === 'string') &&
      typeof parsed.content === 'string'
    ) {
      return { type: 'done', reply: parsed as AiChatReply };
    }
  } catch {
    // 忽略不可识别的非标准帧
  }

  return null;
}

/**
 * 基于原生 `fetch` + `ReadableStream` 的 SSE 异步生成器，支持显式携带 Bearer Token、
 * 多租户上下文 `X-Tenant-Id` 与 `AbortSignal` 随时中断流式生成。
 */
export async function* streamAiChatEvents(
  payload: AiChatRequest,
  signal?: AbortSignal,
): AsyncGenerator<AiStreamEvent, void, void> {
  if (getStoredToken() && isTokenNearExpiry(120)) {
    await tryRefreshAccessToken();
  }

  const doFetch = (token: string | null): Promise<Response> => {
    const headers: Record<string, string> = {
      'Content-Type': 'application/json',
      Accept: 'text/event-stream',
      'X-Tenant-Id': getStoredTenantId(),
    };
    if (token) {
      headers.Authorization = `Bearer ${token}`;
    }
    return fetch(`${API_BASE_URL}/ai/chat/stream`, {
      method: 'POST',
      headers,
      body: JSON.stringify(payload),
      signal,
    });
  };

  let response = await doFetch(getStoredToken());

  // 遇到 HTTP 401 时复用全局单飞刷新机制重试一次，避免长对话期间令牌过期直接断流
  if (response.status === 401 && getStoredToken()) {
    const refreshedToken = await tryRefreshAccessToken();
    if (refreshedToken) {
      response = await doFetch(refreshedToken);
    }
  }

  if (!response.ok) {
    let code = `HTTP_${response.status}`;
    let message = response.statusText || 'AI stream request failed';
    let traceId: string | undefined;
    try {
      const body = (await response.json()) as Partial<ApiResponse<unknown>>;
      if (body?.code) code = String(body.code);
      if (body?.message) message = body.message;
      if (body?.traceId) traceId = body.traceId;
    } catch {
      // 响应非 JSON 时保留 HTTP 状态文案
    }
    if (response.status === 401) {
      notifyUnauthorizedSession({
        errorMessage: traceId ? `${message} (${traceId})` : message,
      });
    }
    throw new ApiClientError(code, message, traceId);
  }

  // 若服务端未返回流体，则回退解析可能存在的标准 JSON 响应
  if (!response.body) {
    throw new ApiClientError('STREAM_UNAVAILABLE', 'ReadableStream is not supported by browser');
  }

  const reader = response.body.getReader();
  const decoder = new TextDecoder('utf-8');
  let buffer = '';

  try {
    while (true) {
      const { value, done } = await reader.read();
      if (done) {
        break;
      }
      // 拼接后再规整 CRLF -> LF，确保跨 chunk 拆分的 `\r` | `\n` 也能精确识别事件边界
      buffer = (buffer + decoder.decode(value, { stream: true })).replace(/\r\n/g, '\n');

      let separatorIndex = buffer.indexOf('\n\n');
      while (separatorIndex !== -1) {
        const frame = buffer.slice(0, separatorIndex);
        buffer = buffer.slice(separatorIndex + 2);
        const event = parseSseFrame(frame);
        if (event) {
          yield event;
        }
        separatorIndex = buffer.indexOf('\n\n');
      }
    }

    // 冲刷 UTF-8 解码器尾部及最后一个未带末尾空行的 SSE 帧
    buffer = (buffer + decoder.decode()).replace(/\r\n/g, '\n');
    if (buffer.trim()) {
      const trailingEvent = parseSseFrame(buffer);
      if (trailingEvent) {
        yield trailingEvent;
      }
    }
  } finally {
    reader.releaseLock();
  }
}

/**
 * 回调风格的 SSE 流式对话入口，消费 `streamAiChatEvents` 并返回最终 `AiChatReply`。
 */
export async function streamAiChat(
  payload: AiChatRequest,
  handlers: AiStreamHandlers = {},
  signal?: AbortSignal,
): Promise<AiChatReply | null> {
  let finalReply: AiChatReply | null = null;

  for await (const event of streamAiChatEvents(payload, signal)) {
    if (event.type === 'delta') {
      handlers.onDelta?.(event.delta);
    } else if (event.type === 'reasoning') {
      handlers.onReasoning?.(event.reasoning);
    } else if (event.type === 'citations') {
      handlers.onCitations?.(event.citations);
    } else if (event.type === 'blocked') {
      handlers.onBlocked?.({
        code: event.code,
        message: event.message,
        content: event.content,
      });
    } else if (event.type === 'done') {
      finalReply = event.reply;
      handlers.onDone?.(event.reply);
    } else if (event.type === 'error') {
      const err = new ApiClientError(event.code, event.message);
      handlers.onError?.(err);
      throw err;
    }
  }

  return finalReply;
}

/**
 * Stage 4 AI 网关、会话对话与企业级 AI 治理接口封装（对应 `/api/v1/ai/*`）。
 */
export const aiApi = {
  // Models (available to any user with ai:chat:use)
  listModels(silent = false): Promise<AiModelOption[]> {
    return http.get<AiModelOption[]>(
      '/ai/models',
      silent ? { headers: { 'X-Silent-Error': '1' } } : undefined,
    );
  },

  // Providers (admin management, requires ai:provider:read)
  listProviders(silent = false): Promise<AiProvider[]> {
    return http.get<AiProvider[]>(
      '/ai/providers',
      silent ? { headers: { 'X-Silent-Error': '1' } } : undefined,
    );
  },

  createProvider(payload: AiProviderPayload): Promise<AiProvider> {
    return http.post<AiProvider>('/ai/providers', payload);
  },

  updateProvider(id: EntityId, payload: AiProviderPayload): Promise<AiProvider> {
    return http.put<AiProvider>(`/ai/providers/${id}`, payload);
  },

  deleteProvider(id: EntityId): Promise<void> {
    return http.delete<void>(`/ai/providers/${id}`);
  },

  testProviderConnectivity(id: EntityId): Promise<ProviderConnectivityResult> {
    return http.post<ProviderConnectivityResult>(`/ai/providers/${id}/test`, undefined, {
      timeout: 30000,
    });
  },

  // Conversations & Chat
  listConversations(): Promise<AiConversation[]> {
    return http.get<AiConversation[]>('/ai/conversations');
  },

  createConversation(payload: CreateConversationPayload = {}): Promise<AiConversation> {
    return http.post<AiConversation>('/ai/conversations', payload);
  },

  listMessages(conversationId: EntityId): Promise<AiMessage[]> {
    return http.get<AiMessage[]>(`/ai/conversations/${conversationId}/messages`);
  },

  deleteConversation(conversationId: EntityId): Promise<void> {
    return http.delete<void>(`/ai/conversations/${conversationId}`);
  },

  chatCompletions(payload: AiChatRequest, signal?: AbortSignal): Promise<AiChatReply> {
    return http.post<AiChatReply>('/ai/chat/completions', payload, {
      timeout: 120000,
      signal,
    });
  },

  streamChat: streamAiChat,
  streamChatEvents: streamAiChatEvents,

  // AI Governance
  listEvents(params: {
    page: number;
    pageSize: number;
    keyword?: string;
  }): Promise<PageResult<AiEventLog>> {
    return http.get<PageResult<AiEventLog>>('/ai/events', {
      params: {
        page: params.page,
        pageSize: params.pageSize,
        keyword: params.keyword?.trim() || '',
      },
    });
  },

  listQuotas(): Promise<AiQuotaPolicy[]> {
    return http.get<AiQuotaPolicy[]>('/ai/quotas');
  },

  createQuota(payload: AiQuotaPolicyPayload): Promise<AiQuotaPolicy> {
    return http.post<AiQuotaPolicy>('/ai/quotas', payload);
  },

  updateQuota(id: EntityId, payload: AiQuotaPolicyPayload): Promise<AiQuotaPolicy> {
    return http.put<AiQuotaPolicy>(`/ai/quotas/${id}`, payload);
  },

  deleteQuota(id: EntityId): Promise<void> {
    return http.delete<void>(`/ai/quotas/${id}`);
  },

  getUsageSummary(silent = false): Promise<AiUsageSummary> {
    return http.get<AiUsageSummary>(
      '/ai/usage/summary',
      silent ? { headers: { 'X-Silent-Error': '1' } } : undefined,
    );
  },

  getUsageTrend(days = 7, silent = false): Promise<DailyUsageTrendItem[]> {
    return http.get<DailyUsageTrendItem[]>('/ai/usage/trend', {
      params: { days },
      ...(silent ? { headers: { 'X-Silent-Error': '1' } } : {}),
    });
  },
};
