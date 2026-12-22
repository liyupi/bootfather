import {
  http,
  triggerBrowserDownload,
  type DownloadResult,
  type PageResult,
} from '@/utils/http';
import type { OnlineSessionSummary } from '@/types/iam';
import type {
  CacheRuntimeStats,
  DatasourcePoolMetrics,
  DictItem,
  DictItemPayload,
  DictType,
  DictTypePayload,
  InfraFileRecord,
  InfraJob,
  InfraJobExecution,
  InfraJobPayload,
  InfraNotice,
  InfraNoticePayload,
  InfraNotifyLog,
  InfraParam,
  InfraParamPayload,
  ParamImportResult,
  PerformanceSnapshot,
  RedisServerInfo,
  SendMessagePayload,
  SensitiveCheckResult,
  SensitiveWordPayload,
  SensitiveWordSummary,
  ServerMetricsView,
  StorageConfigPayload,
  StorageConfigSummary,
  StorageConnectivityResult,
  TenantAccount,
  TenantPackage,
  TenantPackagePayload,
  TenantPayload,
  UserMessageSummary,
} from '@/types/infra';

export interface PlatformMetaResponse {
  brandName: string;
  subtitle: string;
  homepage: string;
  specVersion: string;
  databaseVendor: string;
  nativePgVector: boolean;
  distributedCacheEnabled: boolean;
  virtualThreadActive: boolean;
  telemetryEnabled: boolean;
  openApiSpecUrl: string;
  scalarUiUrl: string;
  enabledPlugins?: string[];
}

export { triggerBrowserDownload };

/**
 * 多租户治理接口封装（对应 `/api/v1/tenants/*`）。
 */
export const tenantApi = {
  list(params: {
    page: number;
    pageSize: number;
    keyword?: string;
  }): Promise<PageResult<TenantAccount>> {
    return http.get<PageResult<TenantAccount>>('/tenants', {
      params: {
        page: params.page,
        pageSize: params.pageSize,
        keyword: params.keyword?.trim() || '',
      },
    });
  },

  create(payload: TenantPayload): Promise<TenantAccount> {
    return http.post<TenantAccount>('/tenants', payload);
  },

  update(id: number, payload: TenantPayload): Promise<TenantAccount> {
    return http.put<TenantAccount>(`/tenants/${id}`, payload);
  },

  remove(id: number): Promise<void> {
    return http.delete<void>(`/tenants/${id}`);
  },

  // Tenant Packages (/api/v1/tenants/packages)
  listPackages(params?: { keyword?: string; status?: string }): Promise<TenantPackage[]> {
    return http.get<TenantPackage[]>('/tenants/packages', {
      params: {
        ...(params?.keyword?.trim() ? { keyword: params.keyword.trim() } : {}),
        ...(params?.status ? { status: params.status } : {}),
      },
    });
  },

  createPackage(payload: TenantPackagePayload): Promise<TenantPackage> {
    return http.post<TenantPackage>('/tenants/packages', payload);
  },

  updatePackage(id: number, payload: TenantPackagePayload): Promise<TenantPackage> {
    return http.put<TenantPackage>(`/tenants/packages/${id}`, payload);
  },

  deletePackage(id: number): Promise<void> {
    return http.delete<void>(`/tenants/packages/${id}`);
  },
};

/**
 * 企业基础设施治理接口封装（对应 `/api/v1/infra/*`）：
 * 数据字典、系统参数 Excel 导入导出、对象存储文件、通知公告与定时调度任务。
 */
export const infraApi = {
  // Dicts
  listDictTypes(): Promise<DictType[]> {
    return http.get<DictType[]>('/infra/dicts/types');
  },

  createDictType(payload: DictTypePayload): Promise<DictType> {
    return http.post<DictType>('/infra/dicts/types', payload);
  },

  updateDictType(id: number, payload: DictTypePayload): Promise<DictType> {
    return http.put<DictType>(`/infra/dicts/types/${id}`, payload);
  },

  deleteDictType(id: number): Promise<void> {
    return http.delete<void>(`/infra/dicts/types/${id}`);
  },

  listDictItems(dictCode: string, silent = false): Promise<DictItem[]> {
    return http.get<DictItem[]>('/infra/dicts/items', {
      params: { dictCode },
      ...(silent ? { headers: { 'X-Silent-Error': '1' } } : {}),
    });
  },

  createDictItem(payload: DictItemPayload): Promise<DictItem> {
    return http.post<DictItem>('/infra/dicts/items', payload);
  },

  updateDictItem(id: number, payload: DictItemPayload): Promise<DictItem> {
    return http.put<DictItem>(`/infra/dicts/items/${id}`, payload);
  },

  deleteDictItem(id: number): Promise<void> {
    return http.delete<void>(`/infra/dicts/items/${id}`);
  },

  // Params
  listParams(params: {
    page: number;
    pageSize: number;
    keyword?: string;
  }): Promise<PageResult<InfraParam>> {
    return http.get<PageResult<InfraParam>>('/infra/params', {
      params: {
        page: params.page,
        pageSize: params.pageSize,
        keyword: params.keyword?.trim() || '',
      },
    });
  },

  createParam(payload: InfraParamPayload): Promise<InfraParam> {
    return http.post<InfraParam>('/infra/params', payload);
  },

  updateParam(id: number, payload: InfraParamPayload): Promise<InfraParam> {
    return http.put<InfraParam>(`/infra/params/${id}`, payload);
  },

  deleteParam(id: number): Promise<void> {
    return http.delete<void>(`/infra/params/${id}`);
  },

  /**
   * 携带 Bearer Token 下载系统参数 `.xlsx` 表格并触发浏览器保存。
   */
  async exportParams(fallbackFilename = 'bootfather-params.xlsx'): Promise<DownloadResult> {
    const result = await http.download('/infra/params/export');
    triggerBrowserDownload(result.blob, result.filename || fallbackFilename);
    return result;
  },

  /**
   * 通过 multipart/form-data 上传 `.xlsx` 文件批量导入系统参数。
   */
  importParams(file: File): Promise<ParamImportResult> {
    const formData = new FormData();
    formData.append('file', file);
    return http.post<ParamImportResult>('/infra/params/import', formData);
  },

  // Files
  listFiles(params: {
    page: number;
    pageSize: number;
    keyword?: string;
  }): Promise<PageResult<InfraFileRecord>> {
    return http.get<PageResult<InfraFileRecord>>('/infra/files', {
      params: {
        page: params.page,
        pageSize: params.pageSize,
        keyword: params.keyword?.trim() || '',
      },
    });
  },

  /**
   * 通过 multipart/form-data（字段名 `file`）上传文件至当前激活的存储提供方（支持进度回调）。
   */
  uploadFile(file: File, onProgress?: (percent: number) => void): Promise<InfraFileRecord> {
    const formData = new FormData();
    formData.append('file', file);
    return http.post<InfraFileRecord>('/infra/files/upload', formData, {
      onUploadProgress: (ev) => {
        if (onProgress && ev.total && ev.total > 0) {
          onProgress(Math.min(100, Math.round((ev.loaded * 100) / ev.total)));
        }
      },
    });
  },

  /**
   * 携带 Bearer Token 下载文件并触发浏览器保存。
   */
  async downloadFile(id: number | string, fallbackFilename: string): Promise<DownloadResult> {
    const result = await http.download(`/infra/files/${id}/download`);
    triggerBrowserDownload(result.blob, result.filename || fallbackFilename);
    return result;
  },

  /**
   * 携带 Bearer Token 以 Blob 方式获取受鉴权在线预览流（适配图片与 PDF）。
   */
  previewFile(id: number | string): Promise<DownloadResult> {
    return http.download(`/infra/files/${id}/preview`);
  },

  deleteFile(id: number | string): Promise<void> {
    return http.delete<void>(`/infra/files/${id}`);
  },

  // Dynamic Storage Configs (/api/v1/infra/storage-configs)
  listStorageConfigs(): Promise<StorageConfigSummary[]> {
    return http.get<StorageConfigSummary[]>('/infra/storage-configs');
  },

  createStorageConfig(payload: StorageConfigPayload): Promise<StorageConfigSummary> {
    return http.post<StorageConfigSummary>('/infra/storage-configs', payload);
  },

  updateStorageConfig(id: number, payload: StorageConfigPayload): Promise<StorageConfigSummary> {
    return http.put<StorageConfigSummary>(`/infra/storage-configs/${id}`, payload);
  },

  activateDefaultStorageConfig(id: number): Promise<StorageConfigSummary> {
    return http.post<StorageConfigSummary>(`/infra/storage-configs/${id}/activate-default`);
  },

  testStorageConfig(id: number): Promise<StorageConnectivityResult> {
    return http.post<StorageConnectivityResult>(`/infra/storage-configs/${id}/test`, undefined, {
      timeout: 30000,
    });
  },

  deleteStorageConfig(id: number): Promise<void> {
    return http.delete<void>(`/infra/storage-configs/${id}`);
  },

  // Sensitive Words DFA (/api/v1/infra/sensitive-words)
  listSensitiveWords(params?: {
    keyword?: string;
    category?: string;
    actionType?: string;
  }): Promise<SensitiveWordSummary[]> {
    return http.get<SensitiveWordSummary[]>('/infra/sensitive-words', {
      params: {
        ...(params?.keyword?.trim() ? { keyword: params.keyword.trim() } : {}),
        ...(params?.category?.trim() ? { category: params.category.trim() } : {}),
        ...(params?.actionType?.trim() ? { actionType: params.actionType.trim() } : {}),
      },
    });
  },

  createSensitiveWord(payload: SensitiveWordPayload): Promise<SensitiveWordSummary> {
    return http.post<SensitiveWordSummary>('/infra/sensitive-words', payload);
  },

  updateSensitiveWord(id: number, payload: SensitiveWordPayload): Promise<SensitiveWordSummary> {
    return http.put<SensitiveWordSummary>(`/infra/sensitive-words/${id}`, payload);
  },

  deleteSensitiveWord(id: number): Promise<void> {
    return http.delete<void>(`/infra/sensitive-words/${id}`);
  },

  testSensitiveWords(text: string): Promise<SensitiveCheckResult> {
    return http.post<SensitiveCheckResult>('/infra/sensitive-words/test', { text });
  },

  // Per-User Messages Inbox (/api/v1/infra/messages)
  listMyMessages(unreadOnly = false, limit = 50): Promise<UserMessageSummary[]> {
    return http.get<UserMessageSummary[]>('/infra/messages/my', {
      params: { unreadOnly, limit },
      headers: { 'X-Silent-Error': '1' },
    });
  },

  getUnreadMessageCount(): Promise<number> {
    return http.get<number>('/infra/messages/unread-count', {
      headers: { 'X-Silent-Error': '1' },
    });
  },

  markMessageRead(id: number): Promise<UserMessageSummary> {
    return http.put<UserMessageSummary>(`/infra/messages/${id}/read`);
  },

  markAllMessagesRead(): Promise<number> {
    return http.put<number>('/infra/messages/read-all');
  },

  sendMessages(payload: SendMessagePayload): Promise<UserMessageSummary[]> {
    return http.post<UserMessageSummary[]>('/infra/messages/send', payload);
  },

  // Notices
  listNotices(params: {
    page: number;
    pageSize: number;
    keyword?: string;
  }): Promise<PageResult<InfraNotice>> {
    return http.get<PageResult<InfraNotice>>('/infra/notices', {
      params: {
        page: params.page,
        pageSize: params.pageSize,
        keyword: params.keyword?.trim() || '',
      },
    });
  },

  createNotice(payload: InfraNoticePayload): Promise<InfraNotice> {
    return http.post<InfraNotice>('/infra/notices', payload);
  },

  updateNotice(id: number, payload: InfraNoticePayload): Promise<InfraNotice> {
    return http.put<InfraNotice>(`/infra/notices/${id}`, payload);
  },

  deleteNotice(id: number): Promise<void> {
    return http.delete<void>(`/infra/notices/${id}`);
  },

  listLatestNotices(limit = 8): Promise<InfraNotice[]> {
    return http.get<InfraNotice[]>('/infra/notices/latest', {
      params: { limit },
      headers: { 'X-Silent-Error': '1' },
    });
  },

  async listNotifyLogs(
    params: {
      page?: number;
      pageSize?: number;
      channelType?: string;
      sendStatus?: string;
      keyword?: string;
    } = {},
  ): Promise<PageResult<InfraNotifyLog>> {
    const raw = await http.get<PageResult<InfraNotifyLog> | InfraNotifyLog[]>(
      '/infra/notices/notify-logs',
      {
        params: {
          page: params.page ?? 1,
          pageSize: params.pageSize ?? 20,
          ...(params.channelType ? { channelType: params.channelType } : {}),
          ...(params.sendStatus ? { sendStatus: params.sendStatus } : {}),
          ...(params.keyword?.trim() ? { keyword: params.keyword.trim() } : {}),
        },
      },
    );
    if (Array.isArray(raw)) {
      return {
        items: raw,
        total: raw.length,
        page: params.page ?? 1,
        pageSize: params.pageSize ?? 20,
        totalPages: 1,
      };
    }
    return raw;
  },

  // Jobs
  listJobs(): Promise<InfraJob[]> {
    return http.get<InfraJob[]>('/infra/jobs');
  },

  createJob(payload: InfraJobPayload): Promise<InfraJob> {
    return http.post<InfraJob>('/infra/jobs', payload);
  },

  updateJob(id: number, payload: InfraJobPayload): Promise<InfraJob> {
    return http.put<InfraJob>(`/infra/jobs/${id}`, payload);
  },

  deleteJob(id: number): Promise<void> {
    return http.delete<void>(`/infra/jobs/${id}`);
  },

  triggerJob(id: number): Promise<InfraJobExecution> {
    return http.post<InfraJobExecution>(`/infra/jobs/${id}/trigger`);
  },

  listJobExecutions(id: number): Promise<InfraJobExecution[]> {
    return http.get<InfraJobExecution[]>(`/infra/jobs/${id}/executions`);
  },

  listJobHandlers(): Promise<string[]> {
    return http.get<string[]>('/infra/jobs/handlers');
  },

  pauseJob(id: number): Promise<InfraJob> {
    return http.post<InfraJob>(`/infra/jobs/${id}/pause`);
  },

  resumeJob(id: number): Promise<InfraJob> {
    return http.post<InfraJob>(`/infra/jobs/${id}/resume`);
  },

  previewCron(expression: string, count = 5): Promise<string[]> {
    return http.get<string[]>('/infra/jobs/preview-cron', {
      params: { expression, count },
    });
  },

  clearJobExecutions(id: number): Promise<number> {
    return http.delete<number>(`/infra/jobs/${id}/executions`);
  },

  // Operations Monitor
  getServerMetrics(silent = false): Promise<ServerMetricsView> {
    return http.get<ServerMetricsView>(
      '/infra/monitor/server',
      silent ? { headers: { 'X-Silent-Error': '1' } } : undefined,
    );
  },

  getDatasourceMetrics(): Promise<DatasourcePoolMetrics> {
    return http.get<DatasourcePoolMetrics>('/infra/monitor/datasource');
  },

  getRedisInfo(): Promise<RedisServerInfo> {
    return http.get<RedisServerInfo>('/infra/monitor/redis');
  },

  listMonitorSessions(keyword?: string): Promise<OnlineSessionSummary[]> {
    return http.get<OnlineSessionSummary[]>('/infra/monitor/sessions', {
      params: keyword?.trim() ? { keyword: keyword.trim() } : undefined,
    });
  },

  getCacheMetrics(): Promise<CacheRuntimeStats> {
    return http.get<CacheRuntimeStats>('/infra/monitor/cache');
  },

  getPerformanceMetrics(): Promise<PerformanceSnapshot> {
    return http.get<PerformanceSnapshot>('/infra/monitor/performance');
  },

  clearL1Cache(): Promise<void> {
    return http.delete<void>('/infra/monitor/cache/l1');
  },

  getPlatformMeta(): Promise<PlatformMetaResponse> {
    return http.get<PlatformMetaResponse>('/public/meta', {
      headers: { 'X-Silent-Error': '1' },
    });
  },
};
