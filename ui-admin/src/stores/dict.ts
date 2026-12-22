import { defineStore } from 'pinia';
import { ref } from 'vue';
import { infraApi } from '@/api/infra';
import type { DictItem } from '@/types/infra';
import { getStoredToken } from '@/utils/http';

/**
 * 数据字典客户端缓存 Store（按 `dictCode` 去重并发请求并缓存启用态字典项）。
 *
 * 配合 `<DictTag>` 与 `<DictSelect>` 复用，避免列表表格每行重复请求后端字典接口。
 */
export const useDictStore = defineStore('dict', () => {
  const cache = ref<Record<string, DictItem[]>>({});
  const inflight = new Map<string, Promise<DictItem[]>>();

  function getItems(dictCode: string): DictItem[] {
    return cache.value[dictCode] ?? [];
  }

  function findItem(dictCode: string, value: string | number | boolean | null | undefined): DictItem | undefined {
    if (value === null || value === undefined) {
      return undefined;
    }
    const target = String(value);
    return getItems(dictCode).find((item) => item.itemValue === target);
  }

  async function ensureDict(dictCode: string, force = false): Promise<DictItem[]> {
    const code = dictCode.trim();
    // 退出登录清理会话时，KeepAlive 缓存的 DictTag/DictSelect 监听会同步触发，无令牌时直接跳过避免 401 请求风暴
    if (!code || !getStoredToken()) {
      return [];
    }
    if (!force && cache.value[code]) {
      return cache.value[code];
    }
    const pending = inflight.get(code);
    if (pending && !force) {
      return pending;
    }
    const task = infraApi
      .listDictItems(code, true)
      .then((items) => {
        const sorted = [...(items ?? [])]
          .filter((item) => item.status !== 'DISABLED')
          .sort((a, b) => (a.sortOrder ?? 0) - (b.sortOrder ?? 0));
        cache.value = { ...cache.value, [code]: sorted };
        return sorted;
      })
      .catch(() => {
        // 瞬时网络/鉴权失败绝不写入空数组毒化缓存，允许下次组件挂载重新拉取
        return [];
      })
      .finally(() => {
        inflight.delete(code);
      });

    inflight.set(code, task);
    return task;
  }

  function invalidate(dictCode?: string): void {
    if (!dictCode) {
      cache.value = {};
      return;
    }
    const next = { ...cache.value };
    delete next[dictCode];
    cache.value = next;
  }

  return {
    cache,
    getItems,
    findItem,
    ensureDict,
    invalidate,
  };
});
