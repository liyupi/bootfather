import { http, type PageResult } from '@/utils/http';
import type { DownloadResult } from '@/utils/http';

/** 兼容后端 64 位雪花主键（大于 JS Number.MAX_SAFE_INTEGER 时序列化为 string）的标识类型。 */
export type EntityId = number | string;

/**
 * ${businessTitle}列表与详情模型（对齐后端 OpenAPI 3.1 契约，模板类型：${templateType}）。
 */
export interface ${entityName}Item {
  id: EntityId;
<#list columns as col>
  ${col.fieldName}<#if !col.required>?</#if>: ${col.tsType}<#if !col.required> | null</#if>;
</#list>
  createdAt?: string | null;
  updatedAt?: string | null;
<#if isTreeTemplate>
  children?: ${entityName}Item[];
</#if>
}

/**
 * ${businessTitle}新增/编辑请求载荷。
 */
export interface ${entityName}Payload {
<#list columns as col>
  ${col.fieldName}<#if !col.required>?</#if>: ${col.tsType};
</#list>
}
<#if isMasterDetailTemplate>

/**
 * ${businessTitle}子表明细项契约。
 */
export interface ${entityName}DetailItem {
  id?: EntityId;
  itemName: string;
  quantity?: number;
  remark?: string;
  [key: string]: unknown;
}
</#if>

/**
 * ${businessTitle}标准 REST 客户端（对应 `/api/v1/${moduleName}/${kebabName}`）。
 */
export const ${entityVar}Api = {
  list(params: { page: number; pageSize: number; keyword?: string }): Promise<PageResult<${entityName}Item>> {
    return http.get<PageResult<${entityName}Item>>('/${moduleName}/${kebabName}', {
      params: {
        page: params.page,
        pageSize: params.pageSize,
        keyword: params.keyword?.trim() || '',
      },
    });
  },
<#if isTreeTemplate>

  tree(keyword?: string): Promise<${entityName}Item[]> {
    return http.get<${entityName}Item[]>('/${moduleName}/${kebabName}/tree', {
      params: {
        keyword: keyword?.trim() || '',
      },
    });
  },
</#if>

  getById(id: EntityId): Promise<${entityName}Item> {
    return http.get<${entityName}Item>(`/${moduleName}/${kebabName}/${r"${id}"}`);
  },

  create(payload: ${entityName}Payload): Promise<${entityName}Item> {
    return http.post<${entityName}Item>('/${moduleName}/${kebabName}', payload);
  },

  update(id: EntityId, payload: ${entityName}Payload): Promise<${entityName}Item> {
    return http.put<${entityName}Item>(`/${moduleName}/${kebabName}/${r"${id}"}`, payload);
  },

  remove(id: EntityId): Promise<void> {
    return http.delete<void>(`/${moduleName}/${kebabName}/${r"${id}"}`);
  },

  batchRemove(ids: EntityId[]): Promise<number> {
    return http.delete<number>('/${moduleName}/${kebabName}/batch', { data: ids });
  },

  exportExcel(keyword?: string): Promise<DownloadResult> {
    return http.download('/${moduleName}/${kebabName}/export', {
      params: {
        keyword: keyword?.trim() || '',
      },
    });
  },
<#if isMasterDetailTemplate>

  listDetails(masterId: EntityId): Promise<${entityName}DetailItem[]> {
    return http.get<${entityName}DetailItem[]>(`/${moduleName}/${kebabName}/${r"${masterId}"}/details`);
  },

  saveDetails(masterId: EntityId, items: ${entityName}DetailItem[]): Promise<number> {
    return http.put<number>(`/${moduleName}/${kebabName}/${r"${masterId}"}/details`, items);
  },
</#if>
};
