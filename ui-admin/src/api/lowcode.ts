import {
  http,
  triggerBrowserDownload,
  type DownloadResult,
  type PageResult,
} from '@/utils/http';
import type {
  AiDraftBlueprintRequest,
  AiGenerateFormRequest,
  CodegenBlueprint,
  CodegenBlueprintDraft,
  CodegenBlueprintPayload,
  CodegenColumnSpec,
  CreateFormSubmissionRequest,
  DbTableSummary,
  FormSchemaDsl,
  FormSubmissionItem,
  GeneratedCodeFile,
  LowCodeFormPayload,
  LowCodeFormSchema,
} from '@/types/lowcode';

/**
 * Stage 7 零代码动态表单引擎与双模代码生成器接口封装。
 *
 * 所有请求统一通过 `http` 客户端自动携带 Bearer Token 与 `X-Tenant-Id`；
 * AI 生成接口放宽超时阈值，ZIP 代码包下载走 `http.download()` 受鉴权二进制流通道。
 */
export const lowcodeApi = {
  // ============================================================================
  // Low-Code Dynamic Forms (/api/v1/lowcode/forms)
  // ============================================================================
  listForms(): Promise<LowCodeFormSchema[]> {
    return http.get<LowCodeFormSchema[]>('/lowcode/forms');
  },

  createForm(payload: LowCodeFormPayload): Promise<LowCodeFormSchema> {
    return http.post<LowCodeFormSchema>('/lowcode/forms', payload);
  },

  updateForm(id: number, payload: LowCodeFormPayload): Promise<LowCodeFormSchema> {
    return http.put<LowCodeFormSchema>(`/lowcode/forms/${id}`, payload);
  },

  deleteForm(id: number): Promise<void> {
    return http.delete<void>(`/lowcode/forms/${id}`);
  },

  aiGenerateForm(payload: AiGenerateFormRequest): Promise<FormSchemaDsl> {
    return http.post<FormSchemaDsl>('/lowcode/forms/ai-generate', payload, {
      timeout: 120000,
    });
  },

  listSubmissions(
    formId: number,
    params: { page?: number; pageSize?: number } = {},
  ): Promise<PageResult<FormSubmissionItem>> {
    return http.get<PageResult<FormSubmissionItem>>(`/lowcode/forms/${formId}/submissions`, {
      params: {
        page: params.page ?? 1,
        pageSize: params.pageSize ?? 20,
      },
    });
  },

  createSubmission(
    formId: number,
    payload: CreateFormSubmissionRequest,
  ): Promise<FormSubmissionItem> {
    return http.post<FormSubmissionItem>(`/lowcode/forms/${formId}/submissions`, payload);
  },

  deleteSubmission(subId: number): Promise<void> {
    return http.delete<void>(`/lowcode/forms/submissions/${subId}`);
  },

  async exportSubmissions(
    formId: number,
    fallbackFilename = `form-${formId}-submissions.xlsx`,
  ): Promise<DownloadResult> {
    const result = await http.download(`/lowcode/forms/${formId}/submissions/export`);
    triggerBrowserDownload(result.blob, result.filename || fallbackFilename);
    return result;
  },

  // ============================================================================
  // Dual-Mode Code Generator (/api/v1/codegen)
  // ============================================================================
  listDbTables(): Promise<DbTableSummary[]> {
    return http.get<DbTableSummary[]>('/codegen/tables');
  },

  listTableColumns(tableName: string): Promise<CodegenColumnSpec[]> {
    return http.get<CodegenColumnSpec[]>(
      `/codegen/tables/${encodeURIComponent(tableName)}/columns`,
    );
  },

  listBlueprints(): Promise<CodegenBlueprint[]> {
    return http.get<CodegenBlueprint[]>('/codegen/blueprints');
  },

  createBlueprint(payload: CodegenBlueprintPayload): Promise<CodegenBlueprint> {
    return http.post<CodegenBlueprint>('/codegen/blueprints', payload);
  },

  updateBlueprint(id: number, payload: CodegenBlueprintPayload): Promise<CodegenBlueprint> {
    return http.put<CodegenBlueprint>(`/codegen/blueprints/${id}`, payload);
  },

  deleteBlueprint(id: number): Promise<void> {
    return http.delete<void>(`/codegen/blueprints/${id}`);
  },

  syncBlueprintFromDb(id: number): Promise<CodegenBlueprint> {
    return http.post<CodegenBlueprint>(`/codegen/blueprints/${id}/sync-db`);
  },

  aiDraftBlueprint(payload: AiDraftBlueprintRequest): Promise<CodegenBlueprintDraft> {
    return http.post<CodegenBlueprintDraft>('/codegen/blueprints/ai-draft', payload, {
      timeout: 120000,
    });
  },

  previewBlueprint(id: number): Promise<GeneratedCodeFile[]> {
    return http.get<GeneratedCodeFile[]>(`/codegen/blueprints/${id}/preview`, {
      timeout: 60000,
    });
  },

  /**
   * 携带 Bearer Token 与租户头下载代码生成 ZIP 压缩包并触发浏览器保存。
   */
  async downloadBlueprintZip(
    id: number,
    fallbackFilename = 'bootfather-codegen.zip',
  ): Promise<DownloadResult> {
    const result = await http.download(`/codegen/blueprints/${id}/download`, {
      timeout: 60000,
    });
    triggerBrowserDownload(result.blob, result.filename || fallbackFilename);
    return result;
  },
};
