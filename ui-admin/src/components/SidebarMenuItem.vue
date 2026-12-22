<script setup lang="ts">
import { computed, ref, watch, type Component } from 'vue';
import { ChevronDown, ChevronRight } from '@lucide/vue';

defineOptions({ name: 'SidebarMenuItem' });

export interface SidebarNavNode {
  id: number | string;
  path?: string;
  label: string;
  icon: Component;
  isDirectory: boolean;
  children: SidebarNavNode[];
}

const props = withDefaults(
  defineProps<{
    node: SidebarNavNode;
    activePath: string;
    collapsed?: boolean;
    depth?: number;
  }>(),
  {
    collapsed: false,
    depth: 0,
  },
);

const emit = defineEmits<{
  (e: 'navigate', path: string): void;
}>();

function matchesPath(target?: string): boolean {
  if (!target) return false;
  if (target === '/') return props.activePath === '/';
  return props.activePath === target || props.activePath.startsWith(`${target}/`);
}

function hasActiveDescendant(item: SidebarNavNode): boolean {
  if (!item.isDirectory && matchesPath(item.path)) {
    return true;
  }
  return item.children.some((child) => hasActiveDescendant(child));
}

const isActive = computed(() => !props.node.isDirectory && matchesPath(props.node.path));
const containsActive = computed(() => props.node.isDirectory && hasActiveDescendant(props.node));
const expanded = ref<boolean>(props.depth === 0 || containsActive.value);

watch(containsActive, (active) => {
  if (active) {
    expanded.value = true;
  }
});

const indentStyle = computed(() => {
  if (props.collapsed || props.depth <= 0) {
    return {};
  }
  return { paddingLeft: `${12 + props.depth * 14}px` };
});

function handleLeafClick(): void {
  if (props.node.path) {
    emit('navigate', props.node.path);
  }
}
</script>

<template>
  <!-- Branch / Directory Node (supports arbitrary N-level nesting) -->
  <div v-if="node.isDirectory && node.children.length > 0" class="space-y-1">
    <!-- Top-level directory in expanded sidebar -->
    <template v-if="depth === 0 && !collapsed">
      <button
        type="button"
        class="w-full flex items-center justify-between px-3 pt-1.5 pb-1 text-[11px] font-semibold uppercase tracking-wider cursor-pointer transition-colors"
        :style="containsActive ? 'color: var(--bf-accent);' : 'color: var(--bf-text-muted);'"
        @click="expanded = !expanded"
      >
        <span class="truncate">{{ node.label }}</span>
        <ChevronDown v-if="expanded" class="w-3.5 h-3.5 shrink-0 opacity-70" />
        <ChevronRight v-else class="w-3.5 h-3.5 shrink-0 opacity-70" />
      </button>
      <div v-show="expanded" class="space-y-1">
        <SidebarMenuItem
          v-for="child in node.children"
          :key="child.id"
          :node="child"
          :active-path="activePath"
          :collapsed="false"
          :depth="depth + 1"
          @navigate="emit('navigate', $event)"
        />
      </div>
    </template>

    <!-- Collapsed sidebar: popover flyout preserving nested children -->
    <template v-else-if="collapsed">
      <el-popover placement="right-start" :width="220" trigger="hover" :show-after="80">
        <template #reference>
          <button
            type="button"
            class="w-full flex items-center justify-center px-0 py-2.5 rounded-lg text-sm font-medium transition-colors cursor-pointer"
            :style="
              containsActive
                ? 'background: var(--bf-accent-soft); color: var(--bf-accent);'
                : 'color: var(--bf-text-secondary);'
            "
          >
            <component :is="node.icon" class="w-4 h-4 shrink-0" />
          </button>
        </template>
        <div class="space-y-1">
          <div
            class="px-2.5 pb-1.5 mb-1 text-xs font-semibold border-b truncate"
            style="color: var(--bf-text-primary); border-color: var(--bf-border-subtle);"
          >
            {{ node.label }}
          </div>
          <SidebarMenuItem
            v-for="child in node.children"
            :key="child.id"
            :node="child"
            :active-path="activePath"
            :collapsed="false"
            :depth="1"
            @navigate="emit('navigate', $event)"
          />
        </div>
      </el-popover>
    </template>

    <!-- Nested 2nd / 3rd+ level sub-directory -->
    <template v-else>
      <button
        type="button"
        class="w-full flex items-center justify-between gap-2 px-3 py-2 rounded-lg text-sm font-medium transition-colors cursor-pointer"
        :style="[
          indentStyle,
          containsActive
            ? 'color: var(--bf-accent);'
            : 'color: var(--bf-text-secondary);',
        ]"
        @click="expanded = !expanded"
      >
        <span class="flex items-center gap-2.5 min-w-0">
          <component :is="node.icon" class="w-4 h-4 shrink-0" />
          <span class="truncate">{{ node.label }}</span>
        </span>
        <ChevronDown v-if="expanded" class="w-3.5 h-3.5 shrink-0 opacity-70" />
        <ChevronRight v-else class="w-3.5 h-3.5 shrink-0 opacity-70" />
      </button>
      <div v-show="expanded" class="space-y-1">
        <SidebarMenuItem
          v-for="child in node.children"
          :key="child.id"
          :node="child"
          :active-path="activePath"
          :collapsed="false"
          :depth="depth + 1"
          @navigate="emit('navigate', $event)"
        />
      </div>
    </template>
  </div>

  <!-- Leaf Menu Item -->
  <el-tooltip
    v-else-if="node.path"
    :content="node.label"
    placement="right"
    :disabled="!collapsed"
  >
    <button
      type="button"
      class="w-full flex items-center gap-3 px-3 py-2.5 rounded-lg text-sm font-medium transition-colors cursor-pointer"
      :class="collapsed ? 'justify-center px-0' : ''"
      :style="[
        !collapsed && depth > 1 ? indentStyle : {},
        isActive
          ? 'background: var(--bf-accent-soft); color: var(--bf-accent);'
          : 'color: var(--bf-text-secondary);',
      ]"
      @click="handleLeafClick"
    >
      <component :is="node.icon" class="w-4 h-4 shrink-0" />
      <span v-if="!collapsed" class="truncate">{{ node.label }}</span>
    </button>
  </el-tooltip>
</template>
