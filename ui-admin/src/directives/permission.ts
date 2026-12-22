import { watchEffect, type DirectiveBinding, type ObjectDirective, type WatchStopHandle } from 'vue';
import { useAuthStore } from '@/stores/auth';

const placeholderMap = new WeakMap<HTMLElement, Comment>();
const requiredMap = new WeakMap<HTMLElement, string | string[] | undefined>();
const stopWatchMap = new WeakMap<HTMLElement, WatchStopHandle>();

function syncElementVisibility(el: HTMLElement, required: string | string[] | undefined): void {
  const authStore = useAuthStore();
  const allowed =
    !required || (Array.isArray(required) && required.length === 0)
      ? true
      : authStore.hasPermission(required);

  if (!allowed) {
    // 使用注释占位节点替换真实 DOM，既确保无权按钮从 DOM 中彻底移除，又不破坏 Vue 3 patch 锚点
    if (!placeholderMap.has(el) && el.parentNode) {
      const comment = document.createComment('v-permission');
      placeholderMap.set(el, comment);
      el.parentNode.replaceChild(comment, el);
    }
  } else {
    const comment = placeholderMap.get(el);
    if (comment && comment.parentNode) {
      comment.parentNode.replaceChild(el, comment);
      placeholderMap.delete(el);
    }
  }
}

/**
 * 细粒度按钮权限指令 `v-permission`（响应式监听认证主体权限变更）。
 *
 * 用法：
 * - `v-permission="'iam:user:write'"`
 * - `v-permission="['iam:user:write', 'iam:user:create']"`
 */
export const permissionDirective: ObjectDirective<HTMLElement, string | string[]> = {
  mounted(el, binding: DirectiveBinding<string | string[]>) {
    requiredMap.set(el, binding.value);
    const stop = watchEffect(() => {
      syncElementVisibility(el, requiredMap.get(el));
    });
    stopWatchMap.set(el, stop);
  },
  updated(el, binding: DirectiveBinding<string | string[]>) {
    requiredMap.set(el, binding.value);
    syncElementVisibility(el, binding.value);
  },
  beforeUnmount(el) {
    stopWatchMap.get(el)?.();
    stopWatchMap.delete(el);
    requiredMap.delete(el);
    const comment = placeholderMap.get(el);
    if (comment?.parentNode) {
      // 在 Vue 卸载前将 el 放回 comment 位置，避免留下孤立 <!--v-permission--> 注释节点或破坏锚点
      comment.parentNode.replaceChild(el, comment);
    }
    placeholderMap.delete(el);
  },
};
