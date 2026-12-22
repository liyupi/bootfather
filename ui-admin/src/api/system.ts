import {
  http,
  triggerBrowserDownload,
  type DownloadResult,
  type PageResult,
} from '@/utils/http';
import type {
  CreateUserPayload,
  DepartmentNode,
  DepartmentPayload,
  LoginRecordItem,
  OperationAuditItem,
  PermissionNode,
  PermissionPayload,
  PositionPayload,
  PositionSummary,
  RolePayload,
  RoleSummary,
  UpdateUserPayload,
  UserSummary,
} from '@/types/iam';

/**
 * 系统治理 IAM CRUD 与安全审计接口封装（对应 `/api/v1/system/*`）。
 */
export const systemApi = {
  // Users
  listUsers(params: {
    page: number;
    pageSize: number;
    keyword?: string;
    departmentId?: number;
  }): Promise<PageResult<UserSummary>> {
    return http.get<PageResult<UserSummary>>('/system/users', {
      params: {
        page: params.page,
        pageSize: params.pageSize,
        keyword: params.keyword?.trim() || '',
        ...(params.departmentId !== undefined ? { departmentId: params.departmentId } : {}),
      },
    });
  },

  createUser(payload: CreateUserPayload): Promise<UserSummary> {
    return http.post<UserSummary>('/system/users', payload);
  },

  updateUser(id: number, payload: UpdateUserPayload): Promise<UserSummary> {
    return http.put<UserSummary>(`/system/users/${id}`, payload);
  },

  deleteUser(id: number): Promise<void> {
    return http.delete<void>(`/system/users/${id}`);
  },

  resetUserPassword(id: number, newPassword: string): Promise<void> {
    return http.put<void>(`/system/users/${id}/reset-password`, { newPassword });
  },

  async exportUsers(departmentId?: number, fallbackFilename = 'bootfather-users.xlsx'): Promise<DownloadResult> {
    const result = await http.download('/system/users/export', {
      params: departmentId !== undefined ? { departmentId } : undefined,
    });
    triggerBrowserDownload(result.blob, result.filename || fallbackFilename);
    return result;
  },

  importUsers(file: File): Promise<{ created: number; updated: number; skipped: number; total: number }> {
    const formData = new FormData();
    formData.append('file', file);
    return http.post<{ created: number; updated: number; skipped: number; total: number }>(
      '/system/users/import',
      formData,
    );
  },

  // Roles
  listRoles(silent = false): Promise<RoleSummary[]> {
    return http.get<RoleSummary[]>(
      '/system/roles',
      silent ? { headers: { 'X-Silent-Error': '1' } } : undefined,
    );
  },

  createRole(payload: RolePayload): Promise<RoleSummary> {
    return http.post<RoleSummary>('/system/roles', payload);
  },

  updateRole(id: number, payload: RolePayload): Promise<RoleSummary> {
    return http.put<RoleSummary>(`/system/roles/${id}`, payload);
  },

  deleteRole(id: number): Promise<void> {
    return http.delete<void>(`/system/roles/${id}`);
  },

  // Permissions / Menus
  getPermissionTree(silent = false): Promise<PermissionNode[]> {
    return http.get<PermissionNode[]>(
      '/system/permissions/tree',
      silent ? { headers: { 'X-Silent-Error': '1' } } : undefined,
    );
  },

  createPermission(payload: PermissionPayload): Promise<PermissionNode> {
    return http.post<PermissionNode>('/system/permissions', payload);
  },

  updatePermission(id: number, payload: PermissionPayload): Promise<PermissionNode> {
    return http.put<PermissionNode>(`/system/permissions/${id}`, payload);
  },

  deletePermission(id: number): Promise<void> {
    return http.delete<void>(`/system/permissions/${id}`);
  },

  // Departments
  getDepartmentTree(silent = false): Promise<DepartmentNode[]> {
    return http.get<DepartmentNode[]>(
      '/system/departments/tree',
      silent ? { headers: { 'X-Silent-Error': '1' } } : undefined,
    );
  },

  createDepartment(payload: DepartmentPayload): Promise<DepartmentNode> {
    return http.post<DepartmentNode>('/system/departments', payload);
  },

  updateDepartment(id: number, payload: DepartmentPayload): Promise<DepartmentNode> {
    return http.put<DepartmentNode>(`/system/departments/${id}`, payload);
  },

  deleteDepartment(id: number): Promise<void> {
    return http.delete<void>(`/system/departments/${id}`);
  },

  // Positions
  listPositions(
    params?: { keyword?: string; status?: string },
    silent = false,
  ): Promise<PositionSummary[]> {
    return http.get<PositionSummary[]>('/system/positions', {
      params: {
        ...(params?.keyword?.trim() ? { keyword: params.keyword.trim() } : {}),
        ...(params?.status ? { status: params.status } : {}),
      },
      ...(silent ? { headers: { 'X-Silent-Error': '1' } } : {}),
    });
  },

  createPosition(payload: PositionPayload): Promise<PositionSummary> {
    return http.post<PositionSummary>('/system/positions', payload);
  },

  updatePosition(id: number, payload: PositionPayload): Promise<PositionSummary> {
    return http.put<PositionSummary>(`/system/positions/${id}`, payload);
  },

  deletePosition(id: number): Promise<void> {
    return http.delete<void>(`/system/positions/${id}`);
  },

  // Audits
  listOperationAudits(params: {
    page: number;
    pageSize: number;
    keyword?: string;
    module?: string;
    success?: boolean;
    startTime?: string;
    endTime?: string;
  }): Promise<PageResult<OperationAuditItem>> {
    return http.get<PageResult<OperationAuditItem>>('/system/audits/operations', {
      params: {
        page: params.page,
        pageSize: params.pageSize,
        ...(params.keyword?.trim() ? { keyword: params.keyword.trim() } : {}),
        ...(params.module?.trim() ? { module: params.module.trim() } : {}),
        ...(params.success !== undefined ? { success: params.success } : {}),
        ...(params.startTime ? { startTime: params.startTime } : {}),
        ...(params.endTime ? { endTime: params.endTime } : {}),
      },
    });
  },

  async exportOperationAudits(
    params: {
      keyword?: string;
      module?: string;
      success?: boolean;
      startTime?: string;
      endTime?: string;
    } = {},
    fallbackFilename = 'bootfather-audit-logs.xlsx',
  ): Promise<DownloadResult> {
    const result = await http.download('/system/audits/operations/export', {
      params: {
        ...(params.keyword?.trim() ? { keyword: params.keyword.trim() } : {}),
        ...(params.module?.trim() ? { module: params.module.trim() } : {}),
        ...(params.success !== undefined ? { success: params.success } : {}),
        ...(params.startTime ? { startTime: params.startTime } : {}),
        ...(params.endTime ? { endTime: params.endTime } : {}),
      },
    });
    triggerBrowserDownload(result.blob, result.filename || fallbackFilename);
    return result;
  },

  listLoginRecords(params: {
    page: number;
    pageSize: number;
    keyword?: string;
    success?: boolean;
    startTime?: string;
    endTime?: string;
  }): Promise<PageResult<LoginRecordItem>> {
    return http.get<PageResult<LoginRecordItem>>('/system/audits/logins', {
      params: {
        page: params.page,
        pageSize: params.pageSize,
        ...(params.keyword?.trim() ? { keyword: params.keyword.trim() } : {}),
        ...(params.success !== undefined ? { success: params.success } : {}),
        ...(params.startTime ? { startTime: params.startTime } : {}),
        ...(params.endTime ? { endTime: params.endTime } : {}),
      },
    });
  },
};
