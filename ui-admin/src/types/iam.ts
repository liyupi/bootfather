/**
 * Stage 2 IAM 认证与权限治理核心契约类型。
 *
 * 字段命名严格对齐后端 OpenAPI 3.1 响应 DTO（100% 净室原创领域模型）。
 */

export type DataScopeLevel = 'ALL' | 'DEPT_AND_CHILDREN' | 'DEPT_ONLY' | 'CUSTOM' | 'SELF_ONLY';

export type RecordStatus = 'ACTIVE' | 'DISABLED';

export type PermissionType = 'DIRECTORY' | 'MENU' | 'BUTTON' | 'API';

export type DeviceType = 'WEB' | 'APP' | 'MINIAPP';

export interface AuthSubject {
  userId: number;
  username: string;
  displayName: string;
  email?: string | null;
  tenantId: number;
  departmentId: number | null;
  accessibleDeptIds: number[];
  roles: string[];
  permissions: string[];
  dataScope: DataScopeLevel;
  deviceType: string;
}

export interface SignInCommand {
  username: string;
  password: string;
  deviceType?: DeviceType | string;
  tenantId?: number | string;
  captchaId?: string;
  captchaCode?: string;
}

export interface CaptchaChallenge {
  enabled: boolean;
  captchaId: string;
  imageBase64: string;
  expiresInSeconds: number;
}

export interface PositionSummary {
  id: number;
  positionCode: string;
  positionName: string;
  gradeCode?: string | null;
  sortOrder: number;
  status: RecordStatus | string;
  remark?: string | null;
  createdAt?: string | null;
}

export interface PositionPayload {
  positionCode: string;
  positionName: string;
  gradeCode?: string;
  sortOrder?: number;
  status?: string;
  remark?: string;
}

export interface SignInResult {
  accessToken: string;
  expiresInSeconds: number;
  subject: AuthSubject;
}

export interface OnlineSessionSummary {
  userId: number;
  username: string;
  displayName: string;
  tenantId: number;
  deviceType: string;
  sessionCreatedAtEpochMs: number;
}

export interface PermissionNode {
  id: number;
  parentId: number;
  permCode: string;
  permName: string;
  permType: PermissionType;
  routePath?: string | null;
  componentPath?: string | null;
  icon?: string | null;
  sortOrder: number;
  visible: number | boolean;
  status: RecordStatus;
  children?: PermissionNode[];
}

export interface PermissionPayload {
  parentId: number;
  permCode: string;
  permName: string;
  permType: PermissionType;
  routePath?: string;
  componentPath?: string;
  icon?: string;
  sortOrder: number;
  visible: number;
  status: RecordStatus;
}

export interface UserSummary {
  id: number;
  username: string;
  displayName: string;
  email?: string | null;
  phoneMasked?: string | null;
  departmentId?: number | null;
  departmentName?: string | null;
  status: RecordStatus;
  roleIds: number[];
  positionIds?: number[];
  createdAt?: string | null;
}

export interface CreateUserPayload {
  username: string;
  password: string;
  displayName: string;
  email?: string;
  phone?: string;
  departmentId?: number | null;
  status: RecordStatus;
  roleIds: number[];
  positionIds?: number[];
}

export interface UpdateUserPayload {
  displayName: string;
  email?: string;
  phone?: string;
  departmentId?: number | null;
  status: RecordStatus;
  roleIds: number[];
  positionIds?: number[];
}

export interface RoleSummary {
  id: number;
  roleCode: string;
  roleName: string;
  dataScope: DataScopeLevel;
  status: RecordStatus;
  description?: string | null;
  permissionIds: number[];
  customDeptIds?: number[];
}

export interface RolePayload {
  roleCode: string;
  roleName: string;
  dataScope: DataScopeLevel;
  status: RecordStatus;
  description?: string;
  permissionIds?: number[];
  customDeptIds?: number[];
}

export interface DepartmentNode {
  id: number;
  parentId: number;
  deptCode: string;
  deptName: string;
  leaderName?: string | null;
  sortOrder: number;
  status: RecordStatus;
  children?: DepartmentNode[];
}

export interface DepartmentPayload {
  parentId: number;
  deptCode: string;
  deptName: string;
  leaderName?: string;
  sortOrder: number;
  status: RecordStatus;
}

export interface OperationAuditItem {
  id: number;
  operatorName: string;
  module: string;
  action: string;
  httpMethod: string;
  requestPath: string;
  clientIp: string;
  success: boolean | number;
  durationMs?: number | null;
  detail?: string | null;
  createdAt: string;
}

export interface LoginRecordItem {
  id: number;
  username: string;
  deviceType: string;
  clientIp: string;
  userAgent?: string | null;
  browser?: string | null;
  osName?: string | null;
  success: boolean | number;
  message?: string | null;
  createdAt: string;
}
