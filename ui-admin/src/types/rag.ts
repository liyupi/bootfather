/**
 * Stage 5 权限感知企业级 RAG（知识库、文档切片、RBAC 向量检索与引用溯源问答）核心契约类型。
 *
 * 字段命名严格对齐后端 OpenAPI 3.1 响应 DTO（100% 净室原创领域模型）。
 */

/**
 * 知识库与文档的访问可见范围枚举。
 *
 * - `PUBLIC`：当前租户内全员可见
 * - `DEPARTMENT`：仅所属部门（及按数据范围授权的组织路径）可见
 * - `ROLE_RESTRICTED`：仅命中 `allowedRoles` 白名单角色的用户可见
 * - `PRIVATE`：仅创建者本人（或超级管理员）可见
 */
export type RagVisibilityScope = 'PUBLIC' | 'DEPARTMENT' | 'ROLE_RESTRICTED' | 'PRIVATE';

export const RAG_VISIBILITY_SCOPES: readonly RagVisibilityScope[] = [
  'PUBLIC',
  'DEPARTMENT',
  'ROLE_RESTRICTED',
  'PRIVATE',
] as const;

/**
 * 知识库实体视图（对应 `/api/v1/rag/kbs`）。
 */
export interface RagKnowledgeBase {
  id: number;
  kbCode: string;
  kbName: string;
  description?: string | null;
  departmentId?: number | null;
  visibilityScope: RagVisibilityScope | string;
  /** 兼容后端以字符串数组或逗号分隔文本返回角色白名单 */
  allowedRoles?: string[] | string | null;
  chunkSize: number;
  chunkOverlap: number;
  documentCount: number;
  chunkCount: number;
  status: string;
  createdAt?: string | null;
}

/**
 * 新增或编辑知识库请求体（对应 `POST /rag/kbs` 与 `PUT /rag/kbs/{id}`）。
 */
export interface RagKnowledgeBasePayload {
  kbCode: string;
  kbName: string;
  description?: string;
  departmentId?: number | string | null;
  visibilityScope: RagVisibilityScope | string;
  /** 逗号分隔的角色编码白名单（仅 `ROLE_RESTRICTED` 生效，如 `FINANCE_STAFF,DEPT_MANAGER`） */
  allowedRoles?: string;
  chunkSize?: number;
  chunkOverlap?: number;
}

/**
 * 知识库文档记录视图（对应 `/api/v1/rag/kbs/{kbId}/documents`）。
 */
export interface RagDocument {
  id: number;
  kbId: number;
  title: string;
  sourceType: string;
  fileName?: string | null;
  originalFilename?: string | null;
  departmentId?: number | null;
  visibilityScope: RagVisibilityScope | string;
  /** 兼容后端以字符串数组或逗号分隔文本返回角色白名单 */
  allowedRoles?: string[] | string | null;
  chunkCount: number;
  status: string;
  indexStatus?: string | null;
  createdAt?: string | null;
}

/**
 * 在线录入文本 / Markdown 文档请求体（对应 `POST /rag/kbs/{kbId}/documents/text`）。
 */
export interface RagTextDocumentPayload {
  title: string;
  content: string;
  departmentId?: number | string | null;
  visibilityScope?: RagVisibilityScope | string;
  /** 逗号分隔的角色编码白名单（仅 `ROLE_RESTRICTED` 生效） */
  allowedRoles?: string;
}

/**
 * 文件上传解析入库请求参数（对应 `POST /rag/kbs/{kbId}/documents/upload` multipart/form-data）。
 */
export interface RagUploadDocumentPayload {
  file: File;
  title?: string;
  departmentId?: number | string | null;
  visibilityScope?: RagVisibilityScope | string;
  /** 支持角色数组或逗号分隔文本，上传时统一规整为逗号分隔串 */
  allowedRoles?: string[] | string;
}

/**
 * 权限感知向量检索命中的单条文档切片与引用溯源信息。
 */
export interface RagCitation {
  /** 后端分配的 1-based 引用编号（对应回答中的 `[1]`、`[2]`） */
  index?: number;
  chunkId: number;
  documentId: number;
  documentTitle: string;
  kbId: number;
  chunkIndex?: number;
  departmentId?: number | null;
  visibilityScope: RagVisibilityScope | string;
  snippet: string;
  /** 兼容直接返回 `content` 字段的检索结构 */
  content?: string | null;
  /** 余弦相似度得分（通常为 0 ~ 1） */
  score: number;
}

/**
 * 向量检索调试器请求体（对应 `POST /rag/search`）。
 */
export interface RagSearchRequest {
  query: string;
  kbIds?: number[];
  topK?: number;
}

/**
 * 向量检索调试器响应体（暴露当前激活的向量引擎类型，便于验证双库适配路径）。
 */
export interface RagSearchResponse {
  hits: RagCitation[];
  /** 当前底层向量检索实现标识，如 `PGVECTOR_NATIVE` / `JDBC_COSINE` */
  vectorEngine: string;
}

/**
 * 带引用溯源的知识库问答请求体（对应 `POST /rag/query`）。
 */
export interface RagQueryRequest {
  question: string;
  kbIds?: number[];
  topK?: number;
  providerCode?: string;
  modelName?: string;
}

/**
 * 带引用溯源的知识库问答响应体（对应 `POST /rag/query`）。
 */
export interface RagQueryResponse {
  answer: string;
  citations: RagCitation[];
  retrievedCount: number;
  providerCode?: string | null;
  modelName?: string | null;
  eventLogId?: number | string | null;
  /** 当前底层向量检索实现标识，如 `PGVECTOR_NATIVE` / `JDBC_COSINE` */
  vectorEngine: string;
}

/**
 * 文档向量切片明细（对应 `GET /rag/documents/{docId}/chunks` 与 `PUT /rag/chunks/{chunkId}`）。
 */
export interface RagChunk {
  id: number;
  kbId: number;
  documentId: number;
  documentTitle: string;
  chunkIndex: number;
  content: string;
  tokenCount: number;
  departmentId?: number | null;
  visibilityScope: RagVisibilityScope | string;
  allowedRoles?: string | null;
  createdAt?: string | null;
}

/**
 * RAG SSE 流式问答事件联合类型（对应 `POST /rag/query/stream`）。
 */
export type RagStreamEvent =
  | { type: 'citations'; citations: RagCitation[]; retrievedCount: number; vectorEngine: string }
  | { type: 'reasoning'; delta: string }
  | { type: 'delta'; delta: string }
  | { type: 'meta'; providerCode?: string; modelName?: string; eventLogId?: number | string | null }
  | {
      type: 'done';
      content?: string;
      reasoningContent?: string;
      providerCode?: string;
      modelName?: string;
      eventLogId?: number | string | null;
      vectorEngine?: string;
      retrievedCount?: number;
    }
  | { type: 'blocked'; code: string; message: string; eventLogId?: number | string | null }
  | { type: 'error'; code: string; message: string };

/**
 * 将后端返回的 `allowedRoles`（数组或逗号分隔字符串）规整为去重后的角色编码数组。
 */
export function normalizeAllowedRoles(raw?: string[] | string | null): string[] {
  if (!raw) {
    return [];
  }
  const list = Array.isArray(raw) ? raw : raw.split(/[,;\s]+/);
  return Array.from(
    new Set(
      list
        .map((item) => item.trim())
        .filter((item) => item.length > 0),
    ),
  );
}

/**
 * 将多选角色编码数组规整为大写去重的逗号分隔字符串，对齐后端 `RagAccessEvaluator.normalizeRolesCsv`。
 */
export function formatAllowedRolesCsv(roles?: string[] | string | null): string {
  return normalizeAllowedRoles(roles)
    .map((role) => role.toUpperCase())
    .join(',');
}
