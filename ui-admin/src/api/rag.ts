import {
  ApiClientError,
  getStoredTenantId,
  getStoredToken,
  http,
  isTokenNearExpiry,
  notifyUnauthorizedSession,
  tryRefreshAccessToken,
  type ApiResponse,
} from '@/utils/http';
import {
  formatAllowedRolesCsv,
  type RagChunk,
  type RagCitation,
  type RagDocument,
  type RagKnowledgeBase,
  type RagKnowledgeBasePayload,
  type RagQueryRequest,
  type RagQueryResponse,
  type RagSearchRequest,
  type RagSearchResponse,
  type RagStreamEvent,
  type RagTextDocumentPayload,
  type RagUploadDocumentPayload,
} from '@/types/rag';

const API_BASE_URL = (import.meta.env.VITE_API_BASE_URL || '/api/v1').replace(/\/+$/, '');

export interface RagStreamHandlers {
  onCitations?: (payload: {
    citations: RagCitation[];
    retrievedCount: number;
    vectorEngine: string;
  }) => void;
  onReasoning?: (delta: string) => void;
  onDelta?: (delta: string) => void;
  onMeta?: (meta: { providerCode?: string; modelName?: string; eventLogId?: number | string | null }) => void;
  onDone?: (payload: {
    content?: string;
    reasoningContent?: string;
    providerCode?: string;
    modelName?: string;
    eventLogId?: number | string | null;
    vectorEngine?: string;
    retrievedCount?: number;
  }) => void;
  onBlocked?: (payload: {
    code: string;
    message: string;
    eventLogId?: number | string | null;
  }) => void;
  onError?: (error: ApiClientError) => void;
}

function parseRagSseFrame(rawFrame: string): RagStreamEvent | null {
  const lines = rawFrame.split('\n');
  let eventName = 'message';
  const dataLines: string[] = [];

  for (const line of lines) {
    if (!line || line.startsWith(':')) continue;
    const colonIdx = line.indexOf(':');
    const field = colonIdx === -1 ? line : line.slice(0, colonIdx);
    let value = colonIdx === -1 ? '' : line.slice(colonIdx + 1);
    if (value.startsWith(' ')) value = value.slice(1);
    if (field === 'event') eventName = value.trim();
    else if (field === 'data') dataLines.push(value);
  }
  if (dataLines.length === 0) return null;
  const rawData = dataLines.join('\n');

  try {
    const parsed = JSON.parse(rawData) as Record<string, unknown>;
    if (eventName === 'citations') {
      return {
        type: 'citations',
        citations: Array.isArray(parsed.citations) ? (parsed.citations as RagCitation[]) : [],
        retrievedCount: Number(parsed.retrievedCount ?? 0),
        vectorEngine: String(parsed.vectorEngine ?? ''),
      };
    }
    if (eventName === 'reasoning') {
      const reasoningText =
        typeof parsed.reasoning === 'string'
          ? parsed.reasoning
          : typeof parsed.delta === 'string'
            ? parsed.delta
            : typeof parsed.content === 'string'
              ? parsed.content
              : '';
      return { type: 'reasoning', delta: reasoningText };
    }
    if (eventName === 'delta') {
      return { type: 'delta', delta: typeof parsed.delta === 'string' ? parsed.delta : '' };
    }
    if (eventName === 'meta') {
      return {
        type: 'meta',
        providerCode: parsed.providerCode ? String(parsed.providerCode) : undefined,
        modelName: parsed.modelName ? String(parsed.modelName) : undefined,
        eventLogId:
          typeof parsed.eventLogId === 'number' || typeof parsed.eventLogId === 'string'
            ? parsed.eventLogId
            : null,
      };
    }
    if (eventName === 'done') {
      return {
        type: 'done',
        content: typeof parsed.content === 'string' ? parsed.content : undefined,
        reasoningContent:
          typeof parsed.reasoningContent === 'string' ? parsed.reasoningContent : undefined,
        providerCode: parsed.providerCode ? String(parsed.providerCode) : undefined,
        modelName: parsed.modelName ? String(parsed.modelName) : undefined,
        eventLogId:
          typeof parsed.eventLogId === 'number' || typeof parsed.eventLogId === 'string'
            ? parsed.eventLogId
            : null,
        vectorEngine: parsed.vectorEngine ? String(parsed.vectorEngine) : undefined,
        retrievedCount:
          typeof parsed.retrievedCount === 'number' ? parsed.retrievedCount : undefined,
      };
    }
    if (eventName === 'blocked') {
      return {
        type: 'blocked',
        code: String(parsed.code || 'AI_GUARD_BLOCKED'),
        message: String(
          parsed.reason || parsed.message || parsed.guardSummary || 'Blocked by AI output guard',
        ),
        eventLogId:
          typeof parsed.eventLogId === 'number' || typeof parsed.eventLogId === 'string'
            ? parsed.eventLogId
            : null,
      };
    }
    if (eventName === 'error') {
      return {
        type: 'error',
        code: String(parsed.code || 'RAG_STREAM_ERROR'),
        message: String(parsed.message || 'RAG stream failed'),
      };
    }
  } catch {
    if (eventName === 'delta') {
      return { type: 'delta', delta: rawData };
    }
  }
  return null;
}

export async function streamRagQuery(
  payload: RagQueryRequest,
  handlers: RagStreamHandlers = {},
  signal?: AbortSignal,
): Promise<void> {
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
    return fetch(`${API_BASE_URL}/rag/query/stream`, {
      method: 'POST',
      headers,
      body: JSON.stringify(payload),
      signal,
    });
  };

  let response = await doFetch(getStoredToken());

  // 遇到 HTTP 401 时尝试单飞续期并重试 1 次，避免流式 RAG 检索因令牌过期直接中断
  if (response.status === 401 && getStoredToken()) {
    const refreshedToken = await tryRefreshAccessToken();
    if (refreshedToken) {
      response = await doFetch(refreshedToken);
    }
  }

  if (!response.ok) {
    let code = `HTTP_${response.status}`;
    let message = response.statusText || 'RAG stream request failed';
    let traceId: string | undefined;
    try {
      const body = (await response.json()) as Partial<ApiResponse<unknown>>;
      if (body?.code) code = String(body.code);
      if (body?.message) message = body.message;
      if (body?.traceId) traceId = body.traceId;
    } catch {
      // keep fallback HTTP status
    }
    if (response.status === 401) {
      notifyUnauthorizedSession({
        errorMessage: traceId ? `${message} (${traceId})` : message,
      });
    }
    const err = new ApiClientError(code, message, traceId);
    handlers.onError?.(err);
    throw err;
  }

  if (!response.body) {
    throw new ApiClientError('STREAM_UNAVAILABLE', 'ReadableStream is unavailable');
  }

  const reader = response.body.getReader();
  const decoder = new TextDecoder('utf-8');
  let buffer = '';

  const dispatch = (evt: RagStreamEvent | null): void => {
    if (!evt) return;
    if (evt.type === 'citations') {
      handlers.onCitations?.(evt);
    } else if (evt.type === 'reasoning') {
      handlers.onReasoning?.(evt.delta);
    } else if (evt.type === 'delta') {
      handlers.onDelta?.(evt.delta);
    } else if (evt.type === 'meta') {
      handlers.onMeta?.(evt);
    } else if (evt.type === 'done') {
      handlers.onDone?.(evt);
    } else if (evt.type === 'blocked') {
      handlers.onBlocked?.(evt);
    } else if (evt.type === 'error') {
      const err = new ApiClientError(evt.code, evt.message);
      handlers.onError?.(err);
      throw err;
    }
  };

  try {
    while (true) {
      const { value, done } = await reader.read();
      if (done) break;
      buffer = (buffer + decoder.decode(value, { stream: true })).replace(/\r\n/g, '\n');
      let sep = buffer.indexOf('\n\n');
      while (sep !== -1) {
        const frame = buffer.slice(0, sep);
        buffer = buffer.slice(sep + 2);
        dispatch(parseRagSseFrame(frame));
        sep = buffer.indexOf('\n\n');
      }
    }
    buffer = (buffer + decoder.decode()).replace(/\r\n/g, '\n');
    if (buffer.trim()) {
      dispatch(parseRagSseFrame(buffer));
    }
  } finally {
    reader.releaseLock();
  }
}

/**
 * Stage 5 权限感知企业级 RAG 接口封装（对应 `/api/v1/rag/*`）。
 *
 * 所有请求均通过统一 `http` 客户端自动注入 `Authorization: Bearer <token>` 与 `X-Tenant-Id`；
 * 上传与问答等耗时接口额外放宽超时阈值，以兼容大文档切片解析与大模型综合生成。
 */
export const ragApi = {
  // Knowledge Bases
  listKnowledgeBases(): Promise<RagKnowledgeBase[]> {
    return http.get<RagKnowledgeBase[]>('/rag/kbs');
  },

  createKnowledgeBase(payload: RagKnowledgeBasePayload): Promise<RagKnowledgeBase> {
    return http.post<RagKnowledgeBase>('/rag/kbs', payload);
  },

  updateKnowledgeBase(id: number, payload: RagKnowledgeBasePayload): Promise<RagKnowledgeBase> {
    return http.put<RagKnowledgeBase>(`/rag/kbs/${id}`, payload);
  },

  deleteKnowledgeBase(id: number): Promise<void> {
    return http.delete<void>(`/rag/kbs/${id}`);
  },

  // Documents
  listDocuments(kbId: number): Promise<RagDocument[]> {
    return http.get<RagDocument[]>(`/rag/kbs/${kbId}/documents`);
  },

  addTextDocument(kbId: number, payload: RagTextDocumentPayload): Promise<RagDocument> {
    return http.post<RagDocument>(`/rag/kbs/${kbId}/documents/text`, payload, {
      timeout: 120000,
    });
  },

  /**
   * 通过 multipart/form-data 上传 `.pdf` / `.md` / `.txt` 文档并触发解析切片入库。
   * 显式附带 Bearer Token 与 `X-Tenant-Id` 请求头，并交由浏览器自动生成 multipart boundary。
   */
  uploadDocument(kbId: number, payload: RagUploadDocumentPayload): Promise<RagDocument> {
    const formData = new FormData();
    formData.append('file', payload.file);

    if (payload.title?.trim()) {
      formData.append('title', payload.title.trim());
    }
    if (payload.departmentId !== undefined && payload.departmentId !== null) {
      formData.append('departmentId', String(payload.departmentId));
    }
    if (payload.visibilityScope) {
      formData.append('visibilityScope', payload.visibilityScope);
    }
    const rolesCsv = formatAllowedRolesCsv(payload.allowedRoles);
    if (rolesCsv) {
      // 逗号分隔形式同时兼容 Spring MVC `@RequestParam String` 与 `@RequestParam List<String>` 绑定
      formData.append('allowedRoles', rolesCsv);
    }

    const headers: Record<string, string> = {
      'X-Tenant-Id': getStoredTenantId(),
    };
    const token = getStoredToken();
    if (token) {
      headers.Authorization = `Bearer ${token}`;
    }

    return http.post<RagDocument>(`/rag/kbs/${kbId}/documents/upload`, formData, {
      headers,
      timeout: 120000,
    });
  },

  deleteDocument(docId: number): Promise<void> {
    return http.delete<void>(`/rag/documents/${docId}`);
  },

  // Document Chunks
  listDocumentChunks(docId: number): Promise<RagChunk[]> {
    return http.get<RagChunk[]>(`/rag/documents/${docId}/chunks`);
  },

  updateChunk(chunkId: number, content: string): Promise<RagChunk> {
    return http.put<RagChunk>(`/rag/chunks/${chunkId}`, { content }, { timeout: 60000 });
  },

  deleteChunk(chunkId: number): Promise<void> {
    return http.delete<void>(`/rag/chunks/${chunkId}`);
  },

  // Permission-Aware Vector Search & Grounded QA
  search(payload: RagSearchRequest): Promise<RagSearchResponse> {
    return http.post<RagSearchResponse>('/rag/search', payload, {
      timeout: 60000,
    });
  },

  query(payload: RagQueryRequest): Promise<RagQueryResponse> {
    return http.post<RagQueryResponse>('/rag/query', payload, {
      timeout: 120000,
    });
  },

  streamQuery: streamRagQuery,
};
