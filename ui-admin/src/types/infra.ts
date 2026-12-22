import type { RecordStatus } from '@/types/iam';

/**
 * Stage 3 多租户与企业基础设施（core-tenant / core-infra）核心契约类型。
 *
 * 字段命名严格对齐后端 OpenAPI 3.1 响应 DTO（100% 净室原创领域模型）。
 */

export type DictTagType = 'primary' | 'success' | 'warning' | 'danger' | 'info';

export type NoticeType = 'ANNOUNCEMENT' | 'NOTIFICATION' | 'MAINTENANCE' | 'ALERT' | string;

export type NoticePublishStatus = 'DRAFT' | 'PUBLISHED' | 'ARCHIVED' | string;

export type JobStatus = 'ACTIVE' | 'PAUSED' | 'DISABLED' | string;

/**
 * 登录页公开有效租户选项（零敏感信息暴露）。
 */
export interface PublicTenantOption {
  id: number | string;
  tenantCode: string;
  tenantName: string;
}

/**
 * 新建租户初始化管理员结果摘要。
 */
export interface TenantBootstrapAdmin {
  rootDepartmentId?: number | null;
  adminRoleId?: number | null;
  adminUserId?: number | null;
  adminUsername?: string | null;
  initialPasswordHint?: string | null;
}

/**
 * SaaS 租户账号实体。
 */
export interface TenantAccount {
  id: number;
  tenantCode: string;
  tenantName: string;
  contactName?: string | null;
  contactPhone?: string | null;
  status: RecordStatus | string;
  packageTier: string;
  packageId?: number | null;
  maxUsers: number;
  expireAt?: string | null;
  createdAt?: string | null;
  bootstrapAdmin?: TenantBootstrapAdmin | null;
}

export interface TenantPayload {
  tenantCode: string;
  tenantName: string;
  contactName?: string;
  contactPhone?: string;
  status: RecordStatus | string;
  packageTier: string;
  packageId?: number | null;
  maxUsers: number;
  expireAt?: string | null;
  adminUsername?: string;
  adminPassword?: string;
}

/**
 * SaaS 租户功能套餐（对应 `/api/v1/tenants/packages`）。
 */
export interface TenantPackage {
  id: number;
  packageCode: string;
  packageName: string;
  permissionIds: number[];
  maxUsersDefault?: number | null;
  status: RecordStatus | string;
  remark?: string | null;
  createdAt?: string | null;
}

export interface TenantPackagePayload {
  packageCode: string;
  packageName: string;
  permissionIds?: number[];
  maxUsersDefault?: number;
  status?: RecordStatus | string;
  remark?: string;
}

/**
 * 数据字典分类。
 */
export interface DictType {
  id: number;
  dictCode: string;
  dictName: string;
  status: RecordStatus | string;
  remark?: string | null;
}

export interface DictTypePayload {
  dictCode: string;
  dictName: string;
  status: RecordStatus | string;
  remark?: string;
}

/**
 * 数据字典键值项。
 */
export interface DictItem {
  id: number;
  dictCode: string;
  itemLabel: string;
  itemValue: string;
  sortOrder: number;
  status: RecordStatus | string;
  tagType?: DictTagType | string | null;
}

export interface DictItemPayload {
  dictCode: string;
  itemLabel: string;
  itemValue: string;
  sortOrder: number;
  status: RecordStatus | string;
  tagType?: DictTagType | string;
}

/**
 * 系统运行参数配置项。
 */
export interface InfraParam {
  id: number;
  paramKey: string;
  paramName: string;
  paramValue: string;
  category?: string | null;
  builtIn: boolean | number;
  remark?: string | null;
  updatedAt?: string | null;
}

export interface InfraParamPayload {
  paramKey: string;
  paramName: string;
  paramValue: string;
  category?: string;
  builtIn?: boolean;
  remark?: string;
}

/**
 * 参数批量 Excel 导入结果兼容契约（支持后端返回计数或统计对象）。
 */
export type ParamImportResult =
  | number
  | {
      imported?: number;
      importedCount?: number;
      created?: number;
      updated?: number;
      total?: number;
      message?: string;
    }
  | void;

/**
 * 统一对象存储文件元数据记录。
 */
export interface InfraFileRecord {
  id: number;
  originalName: string;
  objectKey: string;
  storageProvider: string;
  contentType?: string | null;
  fileSize: number;
  sha256?: string | null;
  createdAt?: string | null;
}

/**
 * 平台通知公告。
 */
export interface InfraNotice {
  id: number;
  title: string;
  content: string;
  noticeType: NoticeType;
  publishStatus: NoticePublishStatus;
  publishedAt?: string | null;
  createdAt?: string | null;
}

export interface InfraNoticePayload {
  title: string;
  content: string;
  noticeType: NoticeType;
  publishStatus: NoticePublishStatus;
}

/**
 * 定时调度任务定义。
 */
export interface InfraJob {
  id: number;
  jobCode: string;
  jobName: string;
  handlerCode: string;
  cronExpression: string;
  jobParams?: string | null;
  status: JobStatus;
  nextFireTime?: string | null;
  createdAt?: string | null;
}

export interface InfraJobPayload {
  jobCode: string;
  jobName: string;
  handlerCode: string;
  cronExpression: string;
  jobParams?: string;
  status: JobStatus;
}

/**
 * 定时任务单次执行记录。
 */
export interface InfraJobExecution {
  id: number;
  jobId: number;
  jobCode: string;
  status: string;
  durationMs: number;
  outputMessage?: string | null;
  executedAt?: string | null;
}

/**
 * 个人站内信收件箱摘要（对应 `/api/v1/infra/messages/*`）。
 */
export interface UserMessageSummary {
  id: number;
  userId: number;
  senderName: string;
  category: string;
  title: string;
  content: string;
  read: boolean;
  readAt?: string | null;
  bizType?: string | null;
  bizId?: string | null;
  createdAt?: string | null;
}

export interface SendMessagePayload {
  userIds: number[];
  title: string;
  content: string;
  category?: string;
  senderName?: string;
  bizType?: string;
  bizId?: string;
}

export type StorageProviderType = 'LOCAL' | 'S3' | 'MINIO' | 'ALIYUN_OSS' | 'TENCENT_COS';

export const STORAGE_PROVIDER_TYPES: readonly StorageProviderType[] = [
  'LOCAL',
  'S3',
  'MINIO',
  'ALIYUN_OSS',
  'TENCENT_COS',
] as const;

/**
 * 动态对象存储配置摘要（对应 `/api/v1/infra/storage-configs`）。
 */
export interface StorageConfigSummary {
  id: number;
  configCode: string;
  configName: string;
  providerType: StorageProviderType | string;
  endpoint?: string | null;
  region?: string | null;
  bucketName?: string | null;
  accessKeyMasked?: string | null;
  secretKeyConfigured: boolean;
  basePath?: string | null;
  publicDomain?: string | null;
  isDefault: boolean;
  status: RecordStatus | string;
  remark?: string | null;
  updatedAt?: string | null;
}

export interface StorageConfigPayload {
  configCode: string;
  configName: string;
  providerType: StorageProviderType | string;
  endpoint?: string;
  region?: string;
  bucketName?: string;
  accessKey?: string;
  secretKey?: string;
  basePath?: string;
  publicDomain?: string;
  isDefault?: boolean;
  status?: RecordStatus | string;
  remark?: string;
}

/**
 * 对象存储配置连通性探测响应（对应 `POST /api/v1/infra/storage-configs/{id}/test`）。
 */
export interface StorageConnectivityResult {
  reachable: boolean;
  providerType: string;
  latencyMs: number;
  message: string;
}

/**
 * 邮件 / 短信 / 企微等外部通道通知发送审计记录（对应 `bf_infra_notify_log`）。
 */
export interface InfraNotifyLog {
  id: number;
  channelType: string;
  recipient: string;
  subject?: string | null;
  contentDigest?: string | null;
  sendStatus: 'SUCCESS' | 'FAILED' | 'SIMULATED' | string;
  providerCode?: string | null;
  errorMessage?: string | null;
  createdAt?: string | null;
}

/**
 * 敏感词 DFA 词库词条（对应 `/api/v1/infra/sensitive-words`）。
 */
export interface SensitiveWordSummary {
  id: number;
  word: string;
  category: string;
  actionType: 'REPLACE' | 'BLOCK' | string;
  replacement: string;
  status: RecordStatus | string;
  remark?: string | null;
  updatedAt?: string | null;
}

export interface SensitiveWordPayload {
  word: string;
  category?: string;
  actionType?: 'REPLACE' | 'BLOCK' | string;
  replacement?: string;
  status?: RecordStatus | string;
  remark?: string;
}

/**
 * 在线 DFA 敏感词检测结果。
 */
export interface SensitiveCheckResult {
  matchedWords: string[];
  blockAction: boolean;
  sanitized: string;
}

/**
 * HikariCP 数据库连接池运行时指标。
 */
export interface DatasourcePoolMetrics {
  poolName: string;
  available: boolean;
  activeConnections: number;
  idleConnections: number;
  totalConnections: number;
  threadsAwaitingConnection: number;
  maxPoolSize: number;
}

/**
 * Redis 服务端 INFO 运行时指标。
 */
export interface RedisServerInfo {
  connected: boolean;
  version: string;
  mode: string;
  usedMemoryHuman: string;
  usedMemoryBytes: number;
  connectedClients: number;
  uptimeSeconds: number;
  keyspaceHits: number;
  keyspaceMisses: number;
  hitRatePercent: number;
}

/**
 * 节点服务器、JVM、虚拟线程、HikariCP 与 Redis 平台运行时运维指标。
 */
export interface ServerMetricsView {
  jvmName: string;
  jvmVersion: string;
  jvmVendor: string;
  uptimeSeconds: number;
  startedAt: string;
  heapUsedMb: number;
  heapMaxMb: number;
  heapUsagePercent: number;
  nonHeapUsedMb: number;
  threadCount: number;
  daemonThreadCount: number;
  virtualThreadsReady: boolean;
  gcCollectionCount: number;
  gcCollectionTimeMs: number;
  osName: string;
  osArch: string;
  osVersion: string;
  availableProcessors: number;
  systemLoadAverage: number;
  diskTotalGb: number;
  diskFreeGb: number;
  diskUsagePercent: number;
  databaseVendor: string;
  nativePgVector: boolean;
  zeroTelemetryActive: boolean;
  activeCronJobs: number;
  datasourcePool?: DatasourcePoolMetrics | null;
  redisInfo?: RedisServerInfo | null;
}

/**
 * L1 Caffeine + L2 Redisson 多级缓存实时监控统计。
 */
export interface CacheRuntimeStats {
  l1EstimatedSize: number;
  l1HitRate: number;
  l1HitCount: number;
  l1MissCount: number;
  l1EvictionCount: number;
  l2DistributedEnabled: boolean;
  keyPrefix: string;
  l2ApproxKeyCount: number;
}

/**
 * 单条慢 HTTP API 记录（对应 `RuntimePerformanceTracker.SlowApiRecord`）。
 */
export interface SlowApiRecord {
  method: string;
  path: string;
  status: number;
  durationMs: number;
  traceId?: string | null;
  recordedAt?: string | null;
}

/**
 * 单条慢 SQL 模板记录（对应 `RuntimePerformanceTracker.SlowSqlRecord`，仅含脱敏占位符）。
 */
export interface SlowSqlRecord {
  statementId: string;
  sqlPreview: string;
  durationMs: number;
  success: boolean;
  traceId?: string | null;
  recordedAt?: string | null;
}

/**
 * 单个归一化接口累计性能统计（对应 `RuntimePerformanceTracker.EndpointStat`）。
 */
export interface EndpointStat {
  method: string;
  path: string;
  count: number;
  avgDurationMs: number;
  maxDurationMs: number;
  p95DurationMs?: number | null;
  errorCount: number;
  lastSeenAt?: string | null;
}

/**
 * 接口与慢 SQL 运行时性能快照（对应 `GET /api/v1/infra/monitor/performance`）。
 */
export interface PerformanceSnapshot {
  slowApiThresholdMs: number;
  slowSqlThresholdMs: number;
  slowApis: SlowApiRecord[];
  slowSqls: SlowSqlRecord[];
  topEndpoints: EndpointStat[];
}
