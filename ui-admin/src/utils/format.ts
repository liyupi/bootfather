/**
 * 通用时间格式化与树形数据结构辅助函数。
 */

function pad2(n: number): string {
  return String(n).padStart(2, '0');
}

/**
 * 将后端 ISO LocalDateTime 字符串或毫秒时间戳统一格式化为 `YYYY-MM-DD HH:mm:ss`。
 */
export function formatDateTime(value?: string | number | null): string {
  if (value === null || value === undefined || value === '') {
    return '-';
  }
  const date = typeof value === 'number' ? new Date(value) : new Date(value);
  if (Number.isNaN(date.getTime())) {
    return typeof value === 'string' ? value.replace('T', ' ').slice(0, 19) : '-';
  }
  return `${date.getFullYear()}-${pad2(date.getMonth() + 1)}-${pad2(date.getDate())} ${pad2(date.getHours())}:${pad2(date.getMinutes())}:${pad2(date.getSeconds())}`;
}

export interface TreeLikeNode {
  id: number | string;
  children?: TreeLikeNode[];
}

/**
 * 将树形结构深度优先拍平为列表，便于构造 ID 映射表或批量收集节点 ID。
 */
export function flattenTree<T extends TreeLikeNode>(nodes: T[]): T[] {
  const result: T[] = [];
  const walk = (items: T[]): void => {
    for (const item of items) {
      result.push(item);
      if (item.children && item.children.length > 0) {
        walk(item.children as T[]);
      }
    }
  };
  walk(nodes);
  return result;
}

/**
 * 收集目标节点自身及其所有后代节点 ID，用于在编辑父节点选择器中禁止循环挂载。
 */
export function collectSelfAndDescendantIds<T extends TreeLikeNode>(
  nodes: T[],
  targetId: number | string,
): Set<number | string> {
  const ids = new Set<number | string>();
  const targetKey = String(targetId);

  const collectAll = (node: T): void => {
    ids.add(node.id);
    if (node.children) {
      for (const child of node.children as T[]) {
        collectAll(child);
      }
    }
  };

  const findTarget = (items: T[]): boolean => {
    for (const item of items) {
      if (String(item.id) === targetKey) {
        collectAll(item);
        return true;
      }
      if (item.children && findTarget(item.children as T[])) {
        return true;
      }
    }
    return false;
  };

  findTarget(nodes);
  return ids;
}

/**
 * 将字节数格式化为人类可读的文件大小（B / KB / MB / GB）。
 */
export function formatFileSize(bytes?: number | null): string {
  if (bytes === null || bytes === undefined || Number.isNaN(bytes) || bytes < 0) {
    return '-';
  }
  if (bytes < 1024) {
    return `${bytes} B`;
  }
  const units = ['KB', 'MB', 'GB', 'TB'];
  let value = bytes / 1024;
  let unitIndex = 0;
  while (value >= 1024 && unitIndex < units.length - 1) {
    value /= 1024;
    unitIndex += 1;
  }
  return `${value.toFixed(value >= 100 ? 0 : value >= 10 ? 1 : 2)} ${units[unitIndex]}`;
}

/**
 * 将毫秒耗时格式化为易读文本（ms / s / min）。
 */
export function formatDurationMs(ms?: number | null): string {
  if (ms === null || ms === undefined || Number.isNaN(ms) || ms < 0) {
    return '-';
  }
  if (ms < 1000) {
    return `${ms} ms`;
  }
  if (ms < 60_000) {
    return `${(ms / 1000).toFixed(2)} s`;
  }
  const mins = Math.floor(ms / 60_000);
  const secs = Math.round((ms % 60_000) / 1000);
  return `${mins}m ${secs}s`;
}
