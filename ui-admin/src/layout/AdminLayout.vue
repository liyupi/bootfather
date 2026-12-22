<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { useI18n } from 'vue-i18n';
import { ElMessage, ElNotification } from 'element-plus';
import {
  Bell,
  BookOpen,
  Building,
  CheckCheck,
  ChevronDown,
  ChevronRight,
  ExternalLink,
  KeyRound,
  Languages,
  LayoutDashboard,
  LogOut,
  Mail,
  Maximize2,
  Megaphone,
  Menu,
  Minimize2,
  Moon,
  PanelLeftClose,
  PanelLeftOpen,
  Search,
  Send,
  SlidersHorizontal,
  Sun,
  UserCog,
  X,
} from '@lucide/vue';
import { authApi } from '@/api/auth';
import { infraApi, tenantApi } from '@/api/infra';
import { systemApi } from '@/api/system';
import ErrorBoundary from '@/components/ErrorBoundary.vue';
import GithubIcon from '@/components/GithubIcon.vue';
import SidebarMenuItem, { type SidebarNavNode } from '@/components/SidebarMenuItem.vue';
import { BRAND_CONFIG } from '@/config/brand';
import { ACCENT_PRESETS, useAppStore } from '@/stores/app';
import { useAuthStore } from '@/stores/auth';
import type { PermissionNode, UserSummary } from '@/types/iam';
import type { InfraNotice, TenantAccount, UserMessageSummary } from '@/types/infra';
import { formatDateTime } from '@/utils/format';
import {
  getStoredTenantId,
  getStoredToken,
  isTokenNearExpiry,
  notifyUnauthorizedSession,
  setStoredTenantId,
  tryRefreshAccessToken,
} from '@/utils/http';
import { resolveMenuIcon } from '@/utils/icons';

interface OpenTab {
  path: string;
  titleKey: string;
  keepAliveName?: string;
  pinned?: boolean;
}

const { t, locale } = useI18n();
const route = useRoute();
const router = useRouter();
const appStore = useAppStore();
const authStore = useAuthStore();
const collapsed = ref(false);
const mobileDrawerOpen = ref(false);

// --- TagsView & KeepAlive Cache Management ---
const openTabs = ref<OpenTab[]>([
  { path: '/', titleKey: 'nav.overview', keepAliveName: 'OverviewView', pinned: true },
]);

const cachedViewNames = computed<string[]>(() =>
  openTabs.value
    .map((tab) => tab.keepAliveName)
    .filter((name): name is string => Boolean(name)),
);

function normalizeCanonicalPath(path: string): string {
  return path === '/overview' ? '/' : path;
}

function trackRouteTab(
  path: string,
  titleKey?: unknown,
  keepAliveName?: unknown,
  hideInTabs?: unknown,
): void {
  if (!path || path.startsWith('/login') || Boolean(hideInTabs)) {
    return;
  }
  const canonicalPath = normalizeCanonicalPath(path);
  const normalizedKey = typeof titleKey === 'string' && titleKey ? titleKey : 'nav.overview';
  const normalizedKeepAlive =
    typeof keepAliveName === 'string' && keepAliveName ? keepAliveName : undefined;
  const existing = openTabs.value.find((tab) => tab.path === canonicalPath);
  if (!existing) {
    openTabs.value.push({
      path: canonicalPath,
      titleKey: normalizedKey,
      keepAliveName: normalizedKeepAlive,
      pinned: canonicalPath === '/',
    });
  } else if (normalizedKeepAlive && !existing.keepAliveName) {
    existing.keepAliveName = normalizedKeepAlive;
  }
}

function closeTab(targetPath: string): void {
  const idx = openTabs.value.findIndex((tab) => tab.path === targetPath);
  if (idx === -1 || openTabs.value[idx].pinned) {
    return;
  }
  openTabs.value.splice(idx, 1);
  if (normalizeCanonicalPath(route.path) === targetPath) {
    const fallback = openTabs.value[Math.max(0, idx - 1)] ?? openTabs.value[0];
    if (fallback) {
      void router.push(fallback.path);
    }
  }
}

function closeOtherTabs(): void {
  const activePath = normalizeCanonicalPath(route.path);
  openTabs.value = openTabs.value.filter((tab) => tab.pinned || tab.path === activePath);
}

function closeAllTabs(): void {
  openTabs.value = openTabs.value.filter((tab) => tab.pinned);
  if (normalizeCanonicalPath(route.path) !== '/') {
    void router.push('/');
  }
}

watch(
  () => route.path,
  (newPath) => {
    mobileDrawerOpen.value = false;
    trackRouteTab(
      newPath,
      route.meta.titleKey,
      route.meta.keepAliveName,
      route.meta.hideInTabs,
    );
  },
  { immediate: true },
);

function navigateTo(targetPath: string): void {
  mobileDrawerOpen.value = false;
  void router.push(targetPath);
}

/**
 * 后端种子菜单内置权限码/路由到前端 nav.* 国际化键的映射。
 * 英文模式下自动将内置目录与菜单本地化，用户自定义的扩展菜单则保留后端 permName 原文。
 */
const BUILTIN_MENU_I18N_BY_PERM_CODE: Record<string, string> = {
  'iam:system': 'nav.systemGroup',
  'iam:user:read': 'nav.users',
  'iam:role:read': 'nav.roles',
  'iam:menu:read': 'nav.menus',
  'iam:dept:read': 'nav.departments',
  'iam:position:read': 'nav.positions',
  'iam:audit:read': 'nav.audits',
  'infra:root': 'nav.infraGroup',
  'tenant:manage:read': 'nav.tenants',
  'infra:dict:read': 'nav.dicts',
  'infra:param:read': 'nav.params',
  'infra:file:read': 'nav.files',
  'infra:notice:read': 'nav.notices',
  'infra:job:read': 'nav.jobs',
  'infra:monitor:read': 'nav.monitor',
  'ai:root': 'nav.aiGroup',
  'ai:chat:use': 'nav.aiChat',
  'ai:provider:read': 'nav.aiModels',
  'ai:rag:read': 'nav.aiRag',
  'ai:mcp:use': 'nav.aiMcp',
  'ai:workflow:read': 'nav.aiWorkflows',
  'ai:audit:read': 'nav.aiGovernance',
  'lowcode:root': 'nav.lowcodeGroup',
  'lowcode:form:read': 'nav.lowcodeForms',
  'codegen:manage:read': 'nav.lowcodeCodegen',
  'plugin:root': 'nav.pluginsGroup',
  'plugin:aibridge:read': 'nav.pluginAiBridge',
  'plugin:chatbi:read': 'nav.pluginChatBi',
  'plugin:pay:read': 'nav.pluginPay',
  'plugin:social:read': 'nav.pluginSocial',
  'plugin:workflow:read': 'nav.pluginWorkflow',
};

const BUILTIN_MENU_I18N_BY_ROUTE: Record<string, string> = {
  '/system': 'nav.systemGroup',
  '/system/users': 'nav.users',
  '/system/roles': 'nav.roles',
  '/system/menus': 'nav.menus',
  '/system/departments': 'nav.departments',
  '/system/positions': 'nav.positions',
  '/system/audits': 'nav.audits',
  '/infra': 'nav.infraGroup',
  '/tenants': 'nav.tenants',
  '/infra/dicts': 'nav.dicts',
  '/infra/params': 'nav.params',
  '/infra/files': 'nav.files',
  '/infra/notices': 'nav.notices',
  '/infra/jobs': 'nav.jobs',
  '/infra/monitor': 'nav.monitor',
  '/ai': 'nav.aiGroup',
  '/ai/chat': 'nav.aiChat',
  '/ai/models': 'nav.aiModels',
  '/ai/rag': 'nav.aiRag',
  '/ai/mcp': 'nav.aiMcp',
  '/ai/workflows': 'nav.aiWorkflows',
  '/ai/governance': 'nav.aiGovernance',
  '/lowcode': 'nav.lowcodeGroup',
  '/lowcode/forms': 'nav.lowcodeForms',
  '/lowcode/codegen': 'nav.lowcodeCodegen',
  '/plugins': 'nav.pluginsGroup',
  '/plugins/ai-bridge': 'nav.pluginAiBridge',
  '/plugins/chatbi': 'nav.pluginChatBi',
  '/plugins/pay': 'nav.pluginPay',
  '/plugins/social': 'nav.pluginSocial',
  '/plugins/workflow': 'nav.pluginWorkflow',
};

const openApiUrl = ref<string>((import.meta.env.VITE_OPENAPI_URL || '').trim());

function resolveMenuLabel(node: PermissionNode): string {
  if (locale.value === 'en-US') {
    const i18nKey =
      (node.permCode && BUILTIN_MENU_I18N_BY_PERM_CODE[node.permCode]) ||
      (node.routePath && BUILTIN_MENU_I18N_BY_ROUTE[node.routePath]);
    if (i18nKey) {
      return t(i18nKey);
    }
  }
  return node.permName;
}

function isNodeVisible(node: PermissionNode): boolean {
  const visibleFlag = node.visible === undefined ? true : Boolean(node.visible);
  return visibleFlag && node.status !== 'DISABLED';
}

/**
 * 递归构建支持 3 级及任意深度嵌套的侧边栏导航树（自动过滤隐藏节点与按钮级权限节点）。
 */
function buildSidebarNodes(nodes: PermissionNode[]): SidebarNavNode[] {
  const result: SidebarNavNode[] = [];
  for (const node of nodes) {
    if (!isNodeVisible(node)) {
      continue;
    }
    if (node.permType === 'DIRECTORY') {
      const children = buildSidebarNodes(node.children ?? []);
      if (children.length > 0) {
        result.push({
          id: node.id,
          path: node.routePath || undefined,
          label: resolveMenuLabel(node),
          icon: resolveMenuIcon(node.icon, node.routePath),
          isDirectory: true,
          children,
        });
      }
    } else if (node.permType === 'MENU') {
      const nestedChildren = buildSidebarNodes(node.children ?? []);
      if (nestedChildren.length > 0 && !node.routePath) {
        result.push({
          id: node.id,
          label: resolveMenuLabel(node),
          icon: resolveMenuIcon(node.icon, node.routePath),
          isDirectory: true,
          children: nestedChildren,
        });
      } else if (node.routePath) {
        result.push({
          id: node.id,
          path: node.routePath,
          label: resolveMenuLabel(node),
          icon: resolveMenuIcon(node.icon, node.routePath),
          isDirectory: nestedChildren.length > 0,
          children: nestedChildren,
        });
      }
    }
  }
  return result;
}

const dynamicNavNodes = computed<SidebarNavNode[]>(() => buildSidebarNodes(authStore.menuTree));

const currentPageTitle = computed(() => {
  if (typeof route.meta.titleKey === 'string') {
    return t(route.meta.titleKey);
  }
  return t('common.brandSubtitle');
});

/**
 * 顶栏动态面包屑路径：首页显示工作台，子页显示「所属分组 / 当前页面」（自动对齐 N 级菜单层级）。
 */
const breadcrumbs = computed<Array<{ label: string; path?: string }>>(() => {
  const activePath = normalizeCanonicalPath(route.path);
  if (activePath === '/') {
    return [{ label: t('nav.overview') }];
  }

  const findTrail = (nodes: SidebarNavNode[], acc: string[]): string[] | null => {
    for (const node of nodes) {
      if (!node.isDirectory && node.path === activePath) {
        return [...acc, node.label];
      }
      if (node.children.length > 0) {
        const hit = findTrail(node.children, [...acc, node.label]);
        if (hit) return hit;
      }
    }
    return null;
  };

  const menuTrail = findTrail(dynamicNavNodes.value, []);
  if (menuTrail && menuTrail.length > 0) {
    return menuTrail.map((seg) => ({ label: seg }));
  }

  const items: Array<{ label: string; path?: string }> = [];
  if (typeof route.meta.groupKey === 'string' && route.meta.groupKey) {
    items.push({ label: t(route.meta.groupKey) });
  }
  items.push({ label: currentPageTitle.value });
  return items;
});

const brandMonogram = computed(
  () => BRAND_CONFIG.name.replace(/[^A-Z]/g, '').slice(0, 2) || BRAND_CONFIG.name.slice(0, 2).toUpperCase(),
);

const userInitials = computed(() => {
  const name = authStore.subject?.displayName || authStore.subject?.username || brandMonogram.value;
  return name.slice(0, 2).toUpperCase();
});

const dataScopeLabel = computed(() => {
  const scope = authStore.subject?.dataScope;
  return scope ? t(`dataScope.${scope}`) : '-';
});

function isRouteActive(targetPath: string): boolean {
  const activePath = normalizeCanonicalPath(route.path);
  if (targetPath === '/') {
    return activePath === '/';
  }
  return activePath === targetPath || activePath.startsWith(`${targetPath}/`);
}

// --- Fullscreen Toggle ---
const isFullscreen = ref(false);

function syncFullscreenState(): void {
  isFullscreen.value = Boolean(document.fullscreenElement);
}

async function toggleFullscreen(): Promise<void> {
  try {
    if (!document.fullscreenElement) {
      await document.documentElement.requestFullscreen();
    } else {
      await document.exitFullscreen();
    }
  } catch {
    // 某些受限嵌入视口可能不允许全屏，静默降级
  }
}

async function handleSignOut(): Promise<void> {
  stopSseStream();
  await authStore.logout();
  ElMessage.success(t('auth.signOutSuccess'));
  await router.replace('/login');
}

// --- Topbar Utilities: Tenant Switcher, Cmd+K Command Palette ---
const tenants = ref<TenantAccount[]>([]);
const activeTenantId = ref<string>(getStoredTenantId());

const cmdDialogVisible = ref(false);
const cmdQuery = ref('');

function flattenNavForSearch(
  nodes: SidebarNavNode[],
  groupLabel: string,
  acc: Array<{ path: string; label: string; group: string }>,
): void {
  for (const node of nodes) {
    if (node.path && !node.isDirectory) {
      acc.push({ path: node.path, label: node.label, group: groupLabel || BRAND_CONFIG.name });
    }
    if (node.children.length > 0) {
      flattenNavForSearch(node.children, node.label, acc);
    }
  }
}

const flatSearchMenus = computed(() => {
  const list: Array<{ path: string; label: string; group: string }> = [
    { path: '/', label: t('nav.overview'), group: BRAND_CONFIG.name },
  ];
  flattenNavForSearch(dynamicNavNodes.value, '', list);
  const kw = cmdQuery.value.trim().toLowerCase();
  if (!kw) return list;
  return list.filter(
    (m) =>
      m.label.toLowerCase().includes(kw) ||
      m.path.toLowerCase().includes(kw) ||
      m.group.toLowerCase().includes(kw),
  );
});

function handleGlobalKeydown(ev: KeyboardEvent): void {
  if ((ev.metaKey || ev.ctrlKey) && ev.key.toLowerCase() === 'k') {
    ev.preventDefault();
    cmdQuery.value = '';
    cmdDialogVisible.value = true;
  }
}

function jumpFromPalette(path: string): void {
  cmdDialogVisible.value = false;
  navigateTo(path);
}

function handleSwitchTenant(newTenantId: string): void {
  activeTenantId.value = newTenantId;
  setStoredTenantId(newTenantId);
  ElMessage.success(t('layout.tenantSwitched', { id: newTenantId }));
  window.location.reload();
}

// --- Real SSE Notification Stream (/api/v1/infra/notices/stream) + Per-User Inbox Drawer ---
const API_BASE_URL = (import.meta.env.VITE_API_BASE_URL || '/api/v1').replace(/\/+$/, '');
const inboxDrawerOpen = ref(false);
const inboxActiveTab = ref<'messages' | 'notices'>('messages');
const inboxUnreadOnly = ref(false);
const inboxLoading = ref(false);
const unreadMessageCount = ref(0);
const myMessages = ref<UserMessageSummary[]>([]);
const latestNotices = ref<InfraNotice[]>([]);
const sseConnected = ref(false);

let sseAbortController: AbortController | null = null;
let sseReconnectTimer: number | null = null;
let sseReconnectAttempt = 0;
let sseStopped = false;

const filteredMessages = computed(() =>
  inboxUnreadOnly.value ? myMessages.value.filter((m) => !m.read) : myMessages.value,
);

async function loadInboxMessages(): Promise<void> {
  inboxLoading.value = true;
  try {
    const [list, count] = await Promise.all([
      infraApi.listMyMessages(false, 50),
      infraApi.getUnreadMessageCount(),
    ]);
    myMessages.value = list ?? [];
    unreadMessageCount.value = Number(count ?? 0);
  } catch {
    myMessages.value = [];
  } finally {
    inboxLoading.value = false;
  }
}

async function openInboxDrawer(): Promise<void> {
  inboxDrawerOpen.value = true;
  await Promise.all([loadInboxMessages(), loadLatestNotices()]);
}

async function loadLatestNotices(): Promise<void> {
  try {
    latestNotices.value = await infraApi.listLatestNotices(10);
  } catch {
    latestNotices.value = [];
  }
}

async function handleMarkRead(msg: UserMessageSummary): Promise<void> {
  if (msg.read) return;
  try {
    const updated = await infraApi.markMessageRead(msg.id);
    const idx = myMessages.value.findIndex((m) => m.id === msg.id);
    if (idx !== -1) {
      myMessages.value[idx] = updated;
    }
    unreadMessageCount.value = Math.max(0, unreadMessageCount.value - 1);
  } catch {
    // 全局拦截器已提示错误
  }
}

const markingAllRead = ref(false);

async function handleMarkAllRead(): Promise<void> {
  if (unreadMessageCount.value <= 0 || markingAllRead.value) return;
  markingAllRead.value = true;
  try {
    await infraApi.markAllMessagesRead();
    myMessages.value = myMessages.value.map((m) => ({ ...m, read: true }));
    unreadMessageCount.value = 0;
    ElMessage.success(t('inbox.markAllReadSuccess'));
  } catch {
    // 全局拦截器已提示错误
  } finally {
    markingAllRead.value = false;
  }
}

// Admin Send Per-User Message Dialog
const sendMsgDialogVisible = ref(false);
const sendMsgSubmitting = ref(false);
const recipientUsers = ref<UserSummary[]>([]);
const sendMsgForm = reactive({
  userIds: [] as number[],
  category: 'SYSTEM',
  title: '',
  content: '',
});

async function openSendMessageDialog(): Promise<void> {
  sendMsgForm.userIds = [];
  sendMsgForm.category = 'SYSTEM';
  sendMsgForm.title = '';
  sendMsgForm.content = '';
  sendMsgDialogVisible.value = true;
  if (recipientUsers.value.length === 0 && authStore.hasPermission('iam:user:read')) {
    try {
      const res = await systemApi.listUsers({ page: 1, pageSize: 100 });
      recipientUsers.value = res.items ?? [];
    } catch {
      recipientUsers.value = [];
    }
  }
}

async function handleSendMessage(): Promise<void> {
  if (sendMsgSubmitting.value) return;
  if (sendMsgForm.userIds.length === 0 || !sendMsgForm.title.trim() || !sendMsgForm.content.trim()) {
    ElMessage.warning(t('common.requiredField'));
    return;
  }
  sendMsgSubmitting.value = true;
  try {
    await infraApi.sendMessages({
      userIds: sendMsgForm.userIds,
      category: sendMsgForm.category,
      title: sendMsgForm.title.trim(),
      content: sendMsgForm.content.trim(),
    });
    ElMessage.success(t('inbox.sendSuccess'));
    sendMsgDialogVisible.value = false;
    await loadInboxMessages();
  } finally {
    sendMsgSubmitting.value = false;
  }
}

function handleSseEvent(eventName: string, rawData: string): void {
  if (eventName === 'connected') {
    sseConnected.value = true;
    sseReconnectAttempt = 0;
    return;
  }
  try {
    if (eventName === 'message') {
      const incoming = JSON.parse(rawData) as UserMessageSummary;
      if (incoming?.id && !myMessages.value.some((m) => m.id === incoming.id)) {
        myMessages.value = [incoming, ...myMessages.value];
        if (!incoming.read) {
          unreadMessageCount.value += 1;
        }
      }
      ElNotification({
        title: incoming.title || t('inbox.newMessage'),
        message: incoming.content,
        type: 'info',
        duration: 5000,
      });
    } else if (eventName === 'notice') {
      const incoming = JSON.parse(rawData) as InfraNotice;
      if (incoming?.id) {
        latestNotices.value = [
          incoming,
          ...latestNotices.value.filter((n) => n.id !== incoming.id),
        ].slice(0, 12);
      }
      ElNotification({
        title: t('inbox.newNotice'),
        message: incoming.title || incoming.content,
        type: 'warning',
        duration: 5000,
      });
    }
  } catch {
    // 忽略心跳或非 JSON 注释帧
  }
}

function scheduleSseReconnect(): void {
  if (sseStopped || !authStore.isAuthenticated) return;
  if (sseReconnectTimer !== null) {
    window.clearTimeout(sseReconnectTimer);
  }
  const delayMs = Math.min(30_000, 2_000 * Math.pow(2, sseReconnectAttempt));
  sseReconnectAttempt = Math.min(sseReconnectAttempt + 1, 5);
  sseReconnectTimer = window.setTimeout(() => {
    void connectSseStream();
  }, delayMs);
}

const MESSAGE_CATEGORIES = ['SYSTEM', 'SECURITY', 'WORKFLOW', 'BILLING'] as const;

function formatMessageCategory(category?: string | null): string {
  const normalized = (category || 'SYSTEM').toUpperCase();
  const key = `inbox.categories.${normalized}`;
  const translated = t(key);
  return translated === key ? normalized : translated;
}

function formatNoticeType(noticeType?: string | null): string {
  const normalized = (noticeType || 'ANNOUNCEMENT').toUpperCase();
  const key = `notices.types.${normalized}`;
  const translated = t(key);
  return translated === key ? normalized : translated;
}

function handleUserMenuCommand(command: string): void {
  if (command === 'profile') {
    void openAccountDialog('profile');
  } else if (command === 'password') {
    void openAccountDialog('password');
  } else if (command === 'openapi' && openApiUrl.value) {
    window.open(openApiUrl.value, '_blank', 'noopener,noreferrer');
  } else if (command === 'github') {
    window.open(BRAND_CONFIG.githubUrl, '_blank', 'noopener,noreferrer');
  } else if (command === 'docs') {
    window.open(BRAND_CONFIG.docsUrl, '_blank', 'noopener,noreferrer');
  } else if (command === 'logout') {
    void handleSignOut();
  }
}

function handleOpenInboxEvent(): void {
  void openInboxDrawer();
}

async function connectSseStream(): Promise<void> {
  if (sseStopped || !authStore.isAuthenticated) return;
  if (getStoredToken() && isTokenNearExpiry(120)) {
    await tryRefreshAccessToken();
  }
  const token = getStoredToken();
  if (!token) return;

  sseAbortController?.abort();
  const controller = new AbortController();
  sseAbortController = controller;

  const openStream = (bearerToken: string): Promise<Response> =>
    fetch(`${API_BASE_URL}/infra/notices/stream`, {
      method: 'GET',
      headers: {
        Accept: 'text/event-stream',
        Authorization: `Bearer ${bearerToken}`,
        'X-Tenant-Id': getStoredTenantId(),
      },
      signal: controller.signal,
    });

  try {
    let response = await openStream(token);
    // SSE 长连接遇到 401 时单飞续期并重试 1 次，失败后触发全局未认证清理
    if (response.status === 401 && !sseStopped) {
      const refreshedToken = await tryRefreshAccessToken();
      if (refreshedToken) {
        response = await openStream(refreshedToken);
      }
      if (response.status === 401) {
        sseConnected.value = false;
        sseStopped = true;
        notifyUnauthorizedSession();
        return;
      }
    }
    if (!response.ok || !response.body) {
      sseConnected.value = false;
      if (response.status !== 401 && response.status !== 403) {
        scheduleSseReconnect();
      }
      return;
    }

    sseConnected.value = true;
    sseReconnectAttempt = 0;

    const reader = response.body.getReader();
    const decoder = new TextDecoder('utf-8');
    let buffer = '';

    try {
      while (!sseStopped) {
        const { value, done } = await reader.read();
        if (done) break;
        buffer = (buffer + decoder.decode(value, { stream: true })).replace(/\r\n/g, '\n');

        let sepIdx = buffer.indexOf('\n\n');
        while (sepIdx !== -1) {
          const frame = buffer.slice(0, sepIdx);
          buffer = buffer.slice(sepIdx + 2);
          let evtName = 'message';
          const dataLines: string[] = [];
          for (const line of frame.split('\n')) {
            if (!line || line.startsWith(':')) continue;
            const idx = line.indexOf(':');
            const key = idx === -1 ? line : line.slice(0, idx);
            let val = idx === -1 ? '' : line.slice(idx + 1);
            if (val.startsWith(' ')) val = val.slice(1);
            if (key === 'event') evtName = val.trim();
            else if (key === 'data') dataLines.push(val);
          }
          if (dataLines.length > 0) {
            handleSseEvent(evtName, dataLines.join('\n'));
          }
          sepIdx = buffer.indexOf('\n\n');
        }
      }
    } finally {
      try {
        reader.releaseLock();
      } catch {
        // ignore release error when stream already closed
      }
    }
    if (sseAbortController === controller) {
      sseConnected.value = false;
      scheduleSseReconnect();
    }
  } catch {
    if (sseAbortController === controller) {
      sseConnected.value = false;
    }
    if (!controller.signal.aborted && !sseStopped && sseAbortController === controller) {
      scheduleSseReconnect();
    }
  }
}

function stopSseStream(): void {
  sseStopped = true;
  sseConnected.value = false;
  if (sseReconnectTimer !== null) {
    window.clearTimeout(sseReconnectTimer);
    sseReconnectTimer = null;
  }
  sseAbortController?.abort();
  sseAbortController = null;
}

// --- Personal Profile & Change Password Dialog (Unmasked Email Safe Handling) ---
const accountDialogVisible = ref(false);
const accountTab = ref<'profile' | 'password'>('profile');
const accountSaving = ref(false);
const profileLoadingEmail = ref(false);
const profileInitialEmail = ref('');
const profileMaskedHint = ref('');
const profileForm = reactive({ displayName: '', email: '' });
const passwordForm = reactive({ currentPassword: '', newPassword: '', confirmPassword: '' });

async function openAccountDialog(tab: 'profile' | 'password'): Promise<void> {
  accountTab.value = tab;
  profileForm.displayName = authStore.subject?.displayName || '';
  const rawSubjectEmail = authStore.subject?.email?.trim() || '';
  const safeInitial =
    rawSubjectEmail && !rawSubjectEmail.includes('*')
      ? rawSubjectEmail
      : authStore.profileEmail && !authStore.profileEmail.includes('*')
        ? authStore.profileEmail
        : '';
  profileMaskedHint.value = rawSubjectEmail.includes('*') ? rawSubjectEmail : '';
  profileForm.email = safeInitial;
  profileInitialEmail.value = safeInitial;
  passwordForm.currentPassword = '';
  passwordForm.newPassword = '';
  passwordForm.confirmPassword = '';
  accountDialogVisible.value = true;

  if (!safeInitial) {
    profileLoadingEmail.value = true;
    try {
      const resolved = await authStore.resolveCurrentUserEmail();
      if (resolved && !resolved.includes('*') && !profileForm.email) {
        profileForm.email = resolved;
        profileInitialEmail.value = resolved;
        profileMaskedHint.value = '';
      }
    } finally {
      profileLoadingEmail.value = false;
    }
  }
}

async function handleSaveProfile(): Promise<void> {
  if (accountSaving.value) return;
  if (!profileForm.displayName.trim()) {
    ElMessage.warning(t('common.requiredField'));
    return;
  }
  const trimmedEmail = profileForm.email.trim();
  if (trimmedEmail.includes('*')) {
    ElMessage.warning(t('users.maskedEmailWarning'));
    return;
  }
  accountSaving.value = true;
  try {
    const payload: { displayName: string; email?: string } = {
      displayName: profileForm.displayName.trim(),
    };
    // 未获取真实邮箱且保持空白时省略 email 字段，防止将数据库已有邮箱覆写为空串
    if (trimmedEmail) {
      payload.email = trimmedEmail;
    } else if (profileInitialEmail.value) {
      payload.email = '';
    }
    await authApi.updateProfile(payload);
    if (payload.email !== undefined) {
      authStore.setProfileEmail(payload.email);
    }
    await authStore.hydrate(true);
    ElMessage.success(t('common.updateSuccess'));
    accountDialogVisible.value = false;
  } finally {
    accountSaving.value = false;
  }
}

async function handleChangePassword(): Promise<void> {
  if (accountSaving.value) return;
  if (!passwordForm.currentPassword || !passwordForm.newPassword) {
    ElMessage.warning(t('common.requiredField'));
    return;
  }
  if (passwordForm.newPassword !== passwordForm.confirmPassword) {
    ElMessage.warning(t('account.passwordMismatch'));
    return;
  }
  accountSaving.value = true;
  try {
    await authApi.changePassword({
      currentPassword: passwordForm.currentPassword,
      newPassword: passwordForm.newPassword,
    });
    ElMessage.success(t('account.passwordChanged'));
    accountDialogVisible.value = false;
  } finally {
    accountSaving.value = false;
  }
}

async function loadTopbarData(): Promise<void> {
  await Promise.all([
    loadLatestNotices(),
    infraApi
      .getUnreadMessageCount()
      .then((count) => {
        unreadMessageCount.value = Number(count ?? 0);
      })
      .catch(() => {
        unreadMessageCount.value = 0;
      }),
    !import.meta.env.VITE_OPENAPI_URL
      ? infraApi
          .getPlatformMeta()
          .then((meta) => {
            openApiUrl.value = (meta.scalarUiUrl || '').trim();
          })
          .catch(() => {
            openApiUrl.value = '';
          })
      : Promise.resolve(),
  ]);
  if (authStore.isPlatformSuperAdmin && authStore.hasPermission('tenant:manage:read')) {
    try {
      const res = await tenantApi.list({ page: 1, pageSize: 50 });
      const now = Date.now();
      tenants.value = (res.items ?? []).filter(
        (item) =>
          (item.status || '').toUpperCase() === 'ACTIVE' &&
          (!item.expireAt || new Date(item.expireAt).getTime() > now),
      );
    } catch {
      tenants.value = [];
    }
  } else {
    tenants.value = [];
  }
}

onMounted(() => {
  sseStopped = false;
  window.addEventListener('keydown', handleGlobalKeydown);
  window.addEventListener('bf:open-inbox', handleOpenInboxEvent);
  document.addEventListener('fullscreenchange', syncFullscreenState);
  void loadTopbarData();
  void connectSseStream();
});

onBeforeUnmount(() => {
  window.removeEventListener('keydown', handleGlobalKeydown);
  window.removeEventListener('bf:open-inbox', handleOpenInboxEvent);
  document.removeEventListener('fullscreenchange', syncFullscreenState);
  stopSseStream();
});
</script>

<template>
  <div class="min-h-screen flex" style="background: var(--bf-bg-canvas);">
    <!-- Desktop Sidebar (lg and wider) -->
    <aside
      class="hidden lg:flex shrink-0 border-r flex-col transition-all duration-200 sticky top-0 h-screen"
      :class="collapsed ? 'w-[72px]' : 'w-64'"
      style="background: var(--bf-bg-surface); border-color: color-mix(in srgb, var(--bf-border-subtle) 70%, transparent);"
    >
      <!-- Brand lockup (borderless flow into nav, no cross-hair grid lines) -->
      <div
        class="h-14 px-4 flex items-center gap-3 overflow-hidden cursor-pointer shrink-0"
        @click="navigateTo('/')"
      >
        <img
          src="/logo.png"
          :alt="BRAND_CONFIG.name"
          class="w-8 h-8 rounded-xl shrink-0 shadow-xs object-cover"
        />
        <div v-if="!collapsed" class="min-w-0 flex items-baseline gap-2">
          <div class="font-semibold text-[15px] truncate tracking-tight">{{ BRAND_CONFIG.name }}</div>
          <div class="text-[11px] font-mono truncate" style="color: var(--bf-text-muted);">
            v{{ BRAND_CONFIG.specVersion }}
          </div>
        </div>
      </div>

      <!-- Recursive N-level Navigation Tree -->
      <nav class="flex-1 min-h-0 px-3 pt-1 pb-3 space-y-1.5 overflow-y-auto">
        <div>
          <el-tooltip :content="t('nav.overview')" placement="right" :disabled="!collapsed">
            <button
              type="button"
              class="w-full flex items-center gap-3 px-3 py-2.5 rounded-lg text-sm font-medium transition-colors cursor-pointer"
              :class="collapsed ? 'justify-center px-0' : ''"
              :style="
                isRouteActive('/')
                  ? 'background: var(--bf-accent-soft); color: var(--bf-accent);'
                  : 'color: var(--bf-text-secondary);'
              "
              @click="navigateTo('/')"
            >
              <LayoutDashboard class="w-4 h-4 shrink-0" />
              <span v-if="!collapsed" class="truncate">{{ t('nav.overview') }}</span>
            </button>
          </el-tooltip>
        </div>

        <SidebarMenuItem
          v-for="node in dynamicNavNodes"
          :key="node.id"
          :node="node"
          :active-path="route.path"
          :collapsed="collapsed"
          :depth="0"
          @navigate="navigateTo"
        />
      </nav>

      <!-- Slim Sidebar Footer (Community links governed by BRAND_CONFIG.showCommunityLinks) -->
      <div
        class="px-3 py-2.5 border-t shrink-0"
        style="border-color: color-mix(in srgb, var(--bf-border-subtle) 55%, transparent);"
      >
        <div
          v-if="!collapsed && BRAND_CONFIG.showCommunityLinks"
          class="flex items-center justify-between gap-1.5"
        >
          <div class="flex items-center gap-1 min-w-0">
            <a
              :href="BRAND_CONFIG.githubUrl"
              target="_blank"
              rel="noopener noreferrer"
              class="inline-flex items-center gap-1.5 px-2 py-1 rounded-lg text-xs font-medium transition-colors hover:bg-[var(--bf-bg-subtle)]"
              style="color: var(--bf-text-secondary);"
              :title="t('layout.githubRepo')"
            >
              <GithubIcon class="w-3.5 h-3.5 shrink-0" />
              <span>GitHub</span>
            </a>
            <a
              :href="BRAND_CONFIG.docsUrl"
              target="_blank"
              rel="noopener noreferrer"
              class="inline-flex items-center gap-1.5 px-2 py-1 rounded-lg text-xs font-medium transition-colors hover:bg-[var(--bf-bg-subtle)]"
              style="color: var(--bf-text-secondary);"
              :title="t('layout.officialDocs')"
            >
              <BookOpen class="w-3.5 h-3.5 shrink-0" />
              <span>{{ t('layout.docsShort') }}</span>
            </a>
          </div>
          <el-tooltip
            :content="sseConnected ? t('inbox.sseConnected') : t('inbox.sseDisconnected')"
            placement="top"
          >
            <span
              class="w-2 h-2 rounded-full shrink-0 mr-1"
              :class="sseConnected ? 'bg-emerald-500' : 'bg-slate-400'"
            />
          </el-tooltip>
        </div>

        <div
          v-else-if="!collapsed"
          class="flex items-center justify-between px-1.5 py-0.5 text-[11px]"
          style="color: var(--bf-text-muted);"
        >
          <span class="inline-flex items-center gap-1.5">
            <span
              class="w-2 h-2 rounded-full shrink-0"
              :class="sseConnected ? 'bg-emerald-500' : 'bg-slate-400'"
            />
            <span>{{ sseConnected ? t('common.statusOnline') : t('inbox.sseDisconnected') }}</span>
          </span>
          <span class="font-mono">v{{ BRAND_CONFIG.specVersion }}</span>
        </div>

        <div v-else class="flex items-center justify-center">
          <el-tooltip
            v-if="BRAND_CONFIG.showCommunityLinks"
            :content="t('layout.githubRepo')"
            placement="right"
          >
            <a
              :href="BRAND_CONFIG.githubUrl"
              target="_blank"
              rel="noopener noreferrer"
              class="w-9 h-9 rounded-lg flex items-center justify-center transition-colors hover:bg-[var(--bf-bg-subtle)]"
              style="color: var(--bf-text-secondary);"
              :aria-label="t('layout.githubRepo')"
            >
              <GithubIcon class="w-4 h-4" />
            </a>
          </el-tooltip>
          <el-tooltip
            v-else
            :content="sseConnected ? t('inbox.sseConnected') : t('inbox.sseDisconnected')"
            placement="right"
          >
            <span
              class="w-2.5 h-2.5 rounded-full my-2"
              :class="sseConnected ? 'bg-emerald-500' : 'bg-slate-400'"
            />
          </el-tooltip>
        </div>
      </div>
    </aside>

    <!-- Mobile & Tablet Slide-Over Navigation Drawer (< lg) -->
    <el-drawer
      v-model="mobileDrawerOpen"
      direction="ltr"
      size="264px"
      :with-header="false"
      append-to-body
      class="bf-mobile-nav-drawer"
    >
      <div class="h-full flex flex-col" style="background: var(--bf-bg-surface);">
        <div
          class="h-14 px-4 flex items-center gap-3 overflow-hidden cursor-pointer shrink-0"
          @click="navigateTo('/')"
        >
          <img
            src="/logo.png"
            :alt="BRAND_CONFIG.name"
            class="w-8 h-8 rounded-xl shrink-0 shadow-xs object-cover"
          />
          <div class="min-w-0 flex items-baseline gap-2">
            <div class="font-semibold text-[15px] truncate tracking-tight">{{ BRAND_CONFIG.name }}</div>
            <div class="text-[11px] font-mono truncate" style="color: var(--bf-text-muted);">
              v{{ BRAND_CONFIG.specVersion }}
            </div>
          </div>
        </div>

        <div
          v-if="authStore.isPlatformSuperAdmin && tenants.length > 0"
          class="px-3 pt-3 shrink-0"
        >
          <el-select
            :model-value="activeTenantId"
            size="small"
            class="w-full"
            @change="handleSwitchTenant"
          >
            <template #prefix>
              <Building class="w-3.5 h-3.5" />
            </template>
            <el-option
              v-for="tenant in tenants"
              :key="`m-t-${tenant.id}`"
              :label="`#${tenant.id} ${tenant.tenantName}`"
              :value="String(tenant.id)"
            />
          </el-select>
        </div>

        <nav class="flex-1 min-h-0 px-3 py-3 space-y-2 overflow-y-auto">
          <button
            type="button"
            class="w-full flex items-center gap-3 px-3 py-2.5 rounded-lg text-sm font-medium transition-colors cursor-pointer"
            :style="
              isRouteActive('/')
                ? 'background: var(--bf-accent-soft); color: var(--bf-accent);'
                : 'color: var(--bf-text-secondary);'
            "
            @click="navigateTo('/')"
          >
            <LayoutDashboard class="w-4 h-4 shrink-0" />
            <span class="truncate">{{ t('nav.overview') }}</span>
          </button>

          <SidebarMenuItem
            v-for="node in dynamicNavNodes"
            :key="`m-${node.id}`"
            :node="node"
            :active-path="route.path"
            :collapsed="false"
            :depth="0"
            @navigate="navigateTo"
          />
        </nav>

        <div
          class="px-3 py-2.5 border-t shrink-0"
          style="border-color: var(--bf-border-subtle);"
        >
          <div
            v-if="BRAND_CONFIG.showCommunityLinks"
            class="flex items-center justify-between gap-2"
          >
            <div class="flex items-center gap-1">
              <a
                :href="BRAND_CONFIG.githubUrl"
                target="_blank"
                rel="noopener noreferrer"
                class="inline-flex items-center gap-1.5 px-2 py-1 rounded-lg text-xs font-medium"
                style="color: var(--bf-text-secondary);"
              >
                <GithubIcon class="w-3.5 h-3.5 shrink-0" />
                <span>GitHub</span>
              </a>
              <a
                :href="BRAND_CONFIG.docsUrl"
                target="_blank"
                rel="noopener noreferrer"
                class="inline-flex items-center gap-1.5 px-2 py-1 rounded-lg text-xs font-medium"
                style="color: var(--bf-text-secondary);"
              >
                <BookOpen class="w-3.5 h-3.5 shrink-0" />
                <span>{{ t('layout.docsShort') }}</span>
              </a>
            </div>
            <span
              class="w-2 h-2 rounded-full shrink-0"
              :class="sseConnected ? 'bg-emerald-500' : 'bg-slate-400'"
            />
          </div>
          <div
            v-else
            class="flex items-center justify-between px-1.5 text-[11px]"
            style="color: var(--bf-text-muted);"
          >
            <span class="inline-flex items-center gap-1.5">
              <span
                class="w-2 h-2 rounded-full shrink-0"
                :class="sseConnected ? 'bg-emerald-500' : 'bg-slate-400'"
              />
              <span>{{ sseConnected ? t('common.statusOnline') : t('inbox.sseDisconnected') }}</span>
            </span>
            <span class="font-mono">v{{ BRAND_CONFIG.specVersion }}</span>
          </div>
        </div>
      </div>
    </el-drawer>

    <!-- Main workspace -->
    <div class="flex-1 flex flex-col min-w-0">
      <header
        class="sticky top-0 z-20 h-14 px-3 sm:px-5 border-b backdrop-blur-md flex items-center justify-between gap-2 sm:gap-3"
        style="background: color-mix(in srgb, var(--bf-bg-surface) 90%, transparent); border-color: color-mix(in srgb, var(--bf-border-subtle) 65%, transparent);"
      >
        <div class="flex items-center gap-2 min-w-0 flex-1">
          <!-- Mobile/Tablet Drawer Trigger -->
          <el-button
            text
            circle
            class="lg:!hidden shrink-0"
            :title="t('layout.openMenu')"
            :aria-label="t('layout.openMenu')"
            @click="mobileDrawerOpen = true"
          >
            <Menu class="w-4 h-4" />
          </el-button>
          <!-- Desktop Sidebar Collapse Trigger -->
          <el-button
            text
            circle
            class="!hidden lg:!inline-flex shrink-0"
            :title="t('layout.toggleSidebar')"
            :aria-label="t('layout.toggleSidebar')"
            @click="collapsed = !collapsed"
          >
            <PanelLeftOpen v-if="collapsed" class="w-4 h-4" />
            <PanelLeftClose v-else class="w-4 h-4" />
          </el-button>

          <!-- Dynamic Breadcrumb Trail -->
          <nav
            class="hidden sm:flex items-center text-xs min-w-0 flex-1 overflow-hidden"
            aria-label="Breadcrumb"
          >
            <ol class="flex items-center gap-1.5 min-w-0 w-full list-none m-0 p-0">
              <li
                v-for="(crumb, idx) in breadcrumbs"
                :key="`${crumb.label}-${idx}`"
                class="inline-flex items-center gap-1.5"
                :class="
                  idx === breadcrumbs.length - 1
                    ? 'min-w-0 flex-1'
                    : 'shrink-0 max-w-[180px] 2xl:max-w-[240px]'
                "
              >
                <ChevronRight
                  v-if="idx > 0"
                  aria-hidden="true"
                  class="w-3.5 h-3.5 shrink-0"
                  style="color: var(--bf-text-muted);"
                />
                <button
                  v-if="crumb.path && idx < breadcrumbs.length - 1"
                  type="button"
                  class="truncate hover:underline cursor-pointer"
                  :title="crumb.label"
                  style="color: var(--bf-text-muted);"
                  @click="navigateTo(crumb.path)"
                >
                  {{ crumb.label }}
                </button>
                <span
                  v-else
                  class="truncate"
                  :title="crumb.label"
                  :class="idx === breadcrumbs.length - 1 ? 'font-semibold' : ''"
                  :aria-current="idx === breadcrumbs.length - 1 ? 'page' : undefined"
                  :style="
                    idx === breadcrumbs.length - 1
                      ? 'color: var(--bf-text-primary);'
                      : 'color: var(--bf-text-muted);'
                  "
                >
                  {{ crumb.label }}
                </span>
              </li>
            </ol>
          </nav>

          <div class="sm:hidden min-w-0">
            <div class="text-sm font-semibold truncate" style="color: var(--bf-text-primary);">
              {{ currentPageTitle }}
            </div>
          </div>
        </div>

        <div class="bf-topbar-actions flex items-center gap-1.5 sm:gap-2 shrink-0">
          <!-- Cmd+K Quick Search Trigger -->
          <button
            type="button"
            class="hidden md:inline-flex items-center gap-2 h-8 px-2.5 rounded-lg text-xs border transition-colors cursor-pointer shrink-0 hover:border-[var(--bf-accent)]"
            style="border-color: var(--bf-border-subtle); color: var(--bf-text-muted); background: var(--bf-bg-subtle);"
            :title="t('layout.quickSearch')"
            :aria-label="t('layout.quickSearch')"
            @click="cmdQuery = ''; cmdDialogVisible = true"
          >
            <Search class="w-3.5 h-3.5 shrink-0" />
            <span class="hidden xl:inline">{{ t('layout.quickSearch') }}</span>
            <kbd
              class="px-1.5 py-0.5 text-[10px] rounded border font-mono leading-none"
              style="border-color: var(--bf-border-subtle); background: var(--bf-bg-surface);"
            >⌘K</kbd>
          </button>

          <!-- Multi-Tenant Switcher (Platform Super Admin Only) -->
          <div
            v-if="authStore.isPlatformSuperAdmin && tenants.length > 0"
            class="hidden lg:block shrink-0"
          >
            <el-select
              :model-value="activeTenantId"
              size="small"
              class="!w-40 xl:!w-44"
              @change="handleSwitchTenant"
            >
              <template #prefix>
                <Building class="w-3.5 h-3.5" />
              </template>
              <el-option
                v-for="tenant in tenants"
                :key="tenant.id"
                :label="`#${tenant.id} ${tenant.tenantName}`"
                :value="String(tenant.id)"
              />
            </el-select>
          </div>

          <!-- Real-Time Inbox & Notice Bell -->
          <el-button
            text
            circle
            :title="t('inbox.drawerTitle')"
            :aria-label="t('inbox.drawerTitle')"
            @click="openInboxDrawer"
          >
            <el-badge
              :value="unreadMessageCount > 0 ? unreadMessageCount : undefined"
              :is-dot="unreadMessageCount === 0 && latestNotices.length > 0"
              :max="99"
            >
              <Bell class="w-4 h-4" />
            </el-badge>
          </el-button>

          <!-- Unified Appearance & Preferences Popover (Theme, Accent, Language, Fullscreen) -->
          <el-popover placement="bottom-end" :width="256" trigger="click">
            <template #reference>
              <el-button
                text
                circle
                :title="t('layout.preferences')"
                :aria-label="t('layout.preferences')"
              >
                <SlidersHorizontal class="w-4 h-4" />
              </el-button>
            </template>

            <div class="space-y-3.5 text-xs">
              <div class="font-semibold text-[13px]" style="color: var(--bf-text-primary);">
                {{ t('layout.preferences') }}
              </div>

              <!-- Light / Dark Segmented Control -->
              <div class="space-y-1.5">
                <div style="color: var(--bf-text-muted);">{{ t('layout.appearanceMode') }}</div>
                <div
                  class="grid grid-cols-2 gap-1 p-1 rounded-lg border"
                  style="background: var(--bf-bg-subtle); border-color: var(--bf-border-subtle);"
                >
                  <button
                    type="button"
                    class="flex items-center justify-center gap-1.5 py-1.5 rounded-md font-medium transition-all cursor-pointer"
                    :style="
                      !appStore.darkMode
                        ? 'background: var(--bf-bg-surface); color: var(--bf-text-primary); box-shadow: 0 1px 2px rgba(15,23,42,0.08);'
                        : 'color: var(--bf-text-muted);'
                    "
                    @click="appStore.setDarkMode(false)"
                  >
                    <Sun class="w-3.5 h-3.5" />
                    <span>{{ t('common.lightMode') }}</span>
                  </button>
                  <button
                    type="button"
                    class="flex items-center justify-center gap-1.5 py-1.5 rounded-md font-medium transition-all cursor-pointer"
                    :style="
                      appStore.darkMode
                        ? 'background: var(--bf-bg-surface); color: var(--bf-text-primary); box-shadow: 0 1px 2px rgba(0,0,0,0.3);'
                        : 'color: var(--bf-text-muted);'
                    "
                    @click="appStore.setDarkMode(true)"
                  >
                    <Moon class="w-3.5 h-3.5" />
                    <span>{{ t('common.darkMode') }}</span>
                  </button>
                </div>
              </div>

              <!-- Accent Theme Swatches -->
              <div class="space-y-1.5">
                <div style="color: var(--bf-text-muted);">{{ t('layout.accentTheme') }}</div>
                <div class="grid grid-cols-2 gap-1.5">
                  <button
                    v-for="preset in ACCENT_PRESETS"
                    :key="preset.key"
                    type="button"
                    class="flex items-center gap-2 px-2.5 py-1.5 rounded-lg border cursor-pointer transition-colors"
                    :style="
                      appStore.accentTheme === preset.key
                        ? `border-color: ${appStore.darkMode ? preset.dark : preset.light}; background: ${appStore.darkMode ? preset.softDark : preset.softLight}; color: var(--bf-text-primary);`
                        : 'border-color: var(--bf-border-subtle); color: var(--bf-text-secondary);'
                    "
                    @click="appStore.setAccentTheme(preset.key)"
                  >
                    <span
                      class="w-3 h-3 rounded-full shrink-0"
                      :style="{ background: appStore.darkMode ? preset.dark : preset.light }"
                    />
                    <span>{{ t(`layout.accent.${preset.key}`) }}</span>
                  </button>
                </div>
              </div>

              <!-- Language Switch -->
              <div class="space-y-1.5">
                <div class="flex items-center gap-1.5" style="color: var(--bf-text-muted);">
                  <Languages class="w-3.5 h-3.5" />
                  <span>{{ t('common.language') }}</span>
                </div>
                <div
                  class="grid grid-cols-2 gap-1 p-1 rounded-lg border"
                  style="background: var(--bf-bg-subtle); border-color: var(--bf-border-subtle);"
                >
                  <button
                    type="button"
                    class="py-1.5 rounded-md font-medium transition-all cursor-pointer"
                    :style="
                      appStore.locale === 'zh-CN'
                        ? 'background: var(--bf-bg-surface); color: var(--bf-text-primary); box-shadow: 0 1px 2px rgba(15,23,42,0.08);'
                        : 'color: var(--bf-text-muted);'
                    "
                    @click="appStore.setLocale('zh-CN')"
                  >
                    简体中文
                  </button>
                  <button
                    type="button"
                    class="py-1.5 rounded-md font-medium transition-all cursor-pointer"
                    :style="
                      appStore.locale === 'en-US'
                        ? 'background: var(--bf-bg-surface); color: var(--bf-text-primary); box-shadow: 0 1px 2px rgba(15,23,42,0.08);'
                        : 'color: var(--bf-text-muted);'
                    "
                    @click="appStore.setLocale('en-US')"
                  >
                    English
                  </button>
                </div>
              </div>

              <!-- Fullscreen Action -->
              <div class="pt-2 border-t" style="border-color: var(--bf-border-subtle);">
                <button
                  type="button"
                  class="w-full flex items-center justify-between px-2.5 py-1.5 rounded-lg transition-colors cursor-pointer hover:bg-[var(--bf-bg-subtle)]"
                  style="color: var(--bf-text-secondary);"
                  @click="toggleFullscreen"
                >
                  <span class="inline-flex items-center gap-2 font-medium">
                    <Minimize2 v-if="isFullscreen" class="w-3.5 h-3.5" />
                    <Maximize2 v-else class="w-3.5 h-3.5" />
                    <span>{{ isFullscreen ? t('layout.exitFullscreen') : t('layout.fullscreen') }}</span>
                  </span>
                  <span class="text-[11px] font-mono" style="color: var(--bf-text-muted);">F11</span>
                </button>
              </div>
            </div>
          </el-popover>

          <div class="h-4 w-px mx-0.5 hidden sm:block" style="background: var(--bf-border-subtle);" />

          <!-- Authenticated User Dropdown (Profile, Resources, Sign Out) -->
          <el-dropdown
            v-if="authStore.subject"
            trigger="click"
            placement="bottom-end"
            @command="handleUserMenuCommand"
          >
            <button
              type="button"
              class="flex items-center gap-2 p-1 sm:pl-1 sm:pr-2.5 rounded-full sm:rounded-xl border transition-colors cursor-pointer hover:border-[var(--bf-accent)]"
              style="border-color: var(--bf-border-subtle); background: var(--bf-bg-subtle);"
            >
              <div
                class="w-7 h-7 rounded-full sm:rounded-lg flex items-center justify-center text-white text-xs font-semibold shrink-0"
                style="background: linear-gradient(135deg, var(--bf-accent), #0284c7);"
              >
                {{ userInitials }}
              </div>
              <span
                class="hidden sm:inline text-xs font-semibold truncate max-w-[112px]"
                style="color: var(--bf-text-primary);"
              >
                {{ authStore.subject.displayName || authStore.subject.username }}
              </span>
              <ChevronDown class="w-3.5 h-3.5 shrink-0 hidden sm:block" style="color: var(--bf-text-muted);" />
            </button>

            <template #dropdown>
              <el-dropdown-menu class="!w-[272px] !p-2">
                <div class="px-2.5 py-2 space-y-2.5 text-xs select-text">
                  <div class="pb-2 border-b" style="border-color: var(--bf-border-subtle);">
                    <div class="font-semibold text-sm" style="color: var(--bf-text-primary);">
                      {{ authStore.subject.displayName }}
                    </div>
                    <div class="font-mono mt-0.5" style="color: var(--bf-text-muted);">
                      @{{ authStore.subject.username }} · #{{ activeTenantId }}
                    </div>
                  </div>

                  <div class="space-y-1.5">
                    <div class="flex items-center justify-between gap-2">
                      <span style="color: var(--bf-text-muted);">{{ t('auth.rolesLabel') }}</span>
                      <div class="flex flex-wrap justify-end gap-1">
                        <el-tag
                          v-for="role in authStore.roles"
                          :key="role"
                          size="small"
                          effect="plain"
                          class="font-mono"
                        >
                          {{ role }}
                        </el-tag>
                      </div>
                    </div>
                    <div class="flex items-center justify-between gap-2">
                      <span style="color: var(--bf-text-muted);">{{ t('auth.dataScopeLabel') }}</span>
                      <el-tag size="small" type="success" effect="plain">
                        {{ dataScopeLabel }}
                      </el-tag>
                    </div>
                    <div class="flex items-center justify-between gap-2">
                      <span style="color: var(--bf-text-muted);">{{ t('roles.permissionsColumn') }}</span>
                      <span style="color: var(--bf-text-secondary);">
                        {{ t('auth.permissionsCount', { count: authStore.permissions.length }) }}
                      </span>
                    </div>
                  </div>
                </div>

                <el-dropdown-item command="profile" divided>
                  <UserCog class="w-3.5 h-3.5 mr-2 shrink-0" />
                  <span>{{ t('account.profileTab') }}</span>
                </el-dropdown-item>
                <el-dropdown-item command="password">
                  <KeyRound class="w-3.5 h-3.5 mr-2 shrink-0" />
                  <span>{{ t('account.passwordTab') }}</span>
                </el-dropdown-item>

                <!-- Developer & Open-Source Resources -->
                <el-dropdown-item v-if="openApiUrl" command="openapi" divided>
                  <ExternalLink class="w-3.5 h-3.5 mr-2 shrink-0" />
                  <span>{{ t('layout.openApiDocs') }}</span>
                </el-dropdown-item>
                <el-dropdown-item
                  v-if="BRAND_CONFIG.showCommunityLinks"
                  command="github"
                  :divided="!openApiUrl"
                >
                  <GithubIcon class="w-3.5 h-3.5 mr-2 shrink-0" />
                  <span>{{ t('layout.githubRepo') }}</span>
                </el-dropdown-item>
                <el-dropdown-item v-if="BRAND_CONFIG.showCommunityLinks" command="docs">
                  <BookOpen class="w-3.5 h-3.5 mr-2 shrink-0" />
                  <span>{{ t('layout.officialDocs') }}</span>
                </el-dropdown-item>

                <el-dropdown-item command="logout" divided>
                  <LogOut class="w-3.5 h-3.5 mr-2 shrink-0 text-rose-500" />
                  <span class="text-rose-500">{{ t('auth.signOut') }}</span>
                </el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
        </div>
      </header>

      <!-- Smart Multi-Tab Strip: auto-hidden when only 1 tab is open, borderless soft pills on canvas when multitasking -->
      <div
        v-if="openTabs.length > 1"
        class="sticky top-14 z-10 px-3 sm:px-6 pt-2.5 pb-1 flex items-center justify-between gap-2"
        style="background: var(--bf-bg-canvas);"
      >
        <div class="flex items-center gap-1 overflow-x-auto no-scrollbar min-w-0">
          <div
            v-for="tab in openTabs"
            :key="tab.path"
            class="group inline-flex items-center gap-1.5 px-3 py-1 rounded-lg text-xs font-medium shrink-0 cursor-pointer transition-all"
            :class="
              normalizeCanonicalPath(route.path) === tab.path
                ? 'shadow-[0_1px_3px_rgba(15,23,42,0.08)]'
                : 'hover:bg-black/[0.04] dark:hover:bg-white/[0.06]'
            "
            :style="
              normalizeCanonicalPath(route.path) === tab.path
                ? 'background: var(--bf-bg-surface); color: var(--bf-accent);'
                : 'background: transparent; color: var(--bf-text-secondary);'
            "
            @click="navigateTo(tab.path)"
          >
            <span class="truncate max-w-[140px]">{{ t(tab.titleKey) }}</span>
            <button
              v-if="!tab.pinned"
              type="button"
              class="rounded p-0.5 opacity-55 hover:opacity-100 transition-opacity cursor-pointer"
              :title="t('tabs.closeCurrent')"
              @click.stop="closeTab(tab.path)"
            >
              <X class="w-3 h-3" />
            </button>
          </div>
        </div>

        <el-dropdown trigger="click" class="shrink-0">
          <button
            type="button"
            class="inline-flex items-center justify-center w-7 h-7 rounded-lg text-xs cursor-pointer transition-colors hover:bg-black/[0.04] dark:hover:bg-white/[0.06]"
            style="color: var(--bf-text-muted);"
            :title="t('tabs.closeOthers')"
          >
            <ChevronDown class="w-3.5 h-3.5" />
          </button>
          <template #dropdown>
            <el-dropdown-menu>
              <el-dropdown-item @click="closeOtherTabs">{{ t('tabs.closeOthers') }}</el-dropdown-item>
              <el-dropdown-item @click="closeAllTabs">{{ t('tabs.closeAll') }}</el-dropdown-item>
            </el-dropdown-menu>
          </template>
        </el-dropdown>
      </div>

      <main
        class="flex-1 max-w-7xl w-full mx-auto overflow-x-hidden"
        :class="openTabs.length > 1 ? 'px-3 sm:px-6 pt-2.5 pb-6' : 'p-3 sm:p-6'"
      >
        <ErrorBoundary>
          <router-view v-slot="{ Component, route: activeRoute }">
            <KeepAlive :include="cachedViewNames" :max="12">
              <component :is="Component" :key="normalizeCanonicalPath(activeRoute.path)" />
            </KeepAlive>
          </router-view>
        </ErrorBoundary>
      </main>
    </div>

    <!-- Dual-Tab Notification Center Drawer (Inbox + Notices) -->
    <el-drawer
      v-model="inboxDrawerOpen"
      :title="t('inbox.drawerTitle')"
      size="400px"
      direction="rtl"
      append-to-body
      class="bf-inbox-drawer"
    >
      <div class="h-full flex flex-col gap-3 min-w-0 overflow-x-hidden">
        <div class="flex items-center justify-between gap-2 flex-wrap text-xs">
          <div class="flex items-center gap-1.5" style="color: var(--bf-text-muted);">
            <span
              class="w-2 h-2 rounded-full"
              :class="sseConnected ? 'bg-emerald-500' : 'bg-slate-400'"
            />
            <span>{{ sseConnected ? t('inbox.sseConnected') : t('inbox.sseDisconnected') }}</span>
          </div>
          <el-button
            v-permission="'infra:message:write'"
            size="small"
            type="primary"
            plain
            @click="openSendMessageDialog"
          >
            <Send class="w-3.5 h-3.5 mr-1" />
            {{ t('inbox.sendMessage') }}
          </el-button>
        </div>

        <el-tabs v-model="inboxActiveTab" class="flex-1">
          <el-tab-pane name="messages">
            <template #label>
              <span class="inline-flex items-center gap-1.5">
                <Mail class="w-3.5 h-3.5" />
                {{ t('inbox.messagesTab') }}
                <el-tag v-if="unreadMessageCount > 0" size="small" type="danger" round>
                  {{ unreadMessageCount }}
                </el-tag>
              </span>
            </template>

            <div class="space-y-3" v-loading="inboxLoading">
              <div class="flex items-center justify-between gap-2">
                <el-checkbox v-model="inboxUnreadOnly" size="small">
                  {{ t('inbox.unreadOnly') }}
                </el-checkbox>
                <el-button
                  size="small"
                  text
                  type="primary"
                  :disabled="unreadMessageCount === 0"
                  @click="handleMarkAllRead"
                >
                  <CheckCheck class="w-3.5 h-3.5 mr-1" />
                  {{ t('inbox.markAllRead') }}
                </el-button>
              </div>

              <div
                v-if="filteredMessages.length === 0"
                class="py-12 text-center text-xs"
                style="color: var(--bf-text-muted);"
              >
                {{ t('inbox.emptyMessages') }}
              </div>

              <div v-else class="space-y-2 max-h-[68vh] overflow-y-auto pr-1">
                <div
                  v-for="msg in filteredMessages"
                  :key="msg.id"
                  class="p-3 rounded-xl border text-xs space-y-1.5 cursor-pointer transition-colors"
                  :style="
                    msg.read
                      ? 'border-color: var(--bf-border-subtle); background: var(--bf-bg-surface); opacity: 0.78;'
                      : 'border-color: color-mix(in srgb, var(--bf-accent) 40%, var(--bf-border-subtle)); background: var(--bf-accent-soft);'
                  "
                  @click="handleMarkRead(msg)"
                >
                  <div class="flex items-start justify-between gap-2">
                    <div class="flex items-center gap-1.5 min-w-0">
                      <span
                        v-if="!msg.read"
                        class="w-2 h-2 rounded-full shrink-0"
                        style="background: var(--bf-accent);"
                      />
                      <span class="font-semibold truncate" style="color: var(--bf-text-primary);">
                        {{ msg.title }}
                      </span>
                    </div>
                    <el-tag size="small" effect="plain" class="shrink-0">
                      {{ formatMessageCategory(msg.category) }}
                    </el-tag>
                  </div>
                  <p class="leading-relaxed whitespace-pre-wrap" style="color: var(--bf-text-secondary);">
                    {{ msg.content }}
                  </p>
                  <div class="flex items-center justify-between text-[11px]" style="color: var(--bf-text-muted);">
                    <span>{{ msg.senderName }}</span>
                    <span>{{ formatDateTime(msg.createdAt) }}</span>
                  </div>
                </div>
              </div>
            </div>
          </el-tab-pane>

          <el-tab-pane name="notices">
            <template #label>
              <span class="inline-flex items-center gap-1.5">
                <Megaphone class="w-3.5 h-3.5" />
                {{ t('inbox.noticesTab') }}
              </span>
            </template>

            <div class="space-y-2.5">
              <div class="flex justify-end">
                <el-button
                  size="small"
                  text
                  type="primary"
                  @click="inboxDrawerOpen = false; navigateTo('/infra/notices')"
                >
                  {{ t('layout.viewAll') }}
                </el-button>
              </div>
              <div
                v-if="latestNotices.length === 0"
                class="py-12 text-center text-xs"
                style="color: var(--bf-text-muted);"
              >
                {{ t('common.noData') }}
              </div>
              <div
                v-for="item in latestNotices"
                :key="item.id"
                class="p-3 rounded-xl border text-xs space-y-1.5"
                style="border-color: var(--bf-border-subtle); background: var(--bf-bg-subtle);"
              >
                <div class="flex items-center justify-between gap-2">
                  <div class="font-semibold truncate" style="color: var(--bf-text-primary);">
                    {{ item.title }}
                  </div>
                  <el-tag size="small" effect="plain" class="shrink-0">
                    {{ formatNoticeType(item.noticeType) }}
                  </el-tag>
                </div>
                <div class="leading-relaxed line-clamp-3" style="color: var(--bf-text-secondary);">
                  {{ item.content }}
                </div>
                <div class="text-[11px]" style="color: var(--bf-text-muted);">
                  {{ formatDateTime(item.publishedAt || item.createdAt) }}
                </div>
              </div>
            </div>
          </el-tab-pane>
        </el-tabs>
      </div>
    </el-drawer>

    <!-- Admin Send Per-User Message Dialog -->
    <el-dialog
      v-model="sendMsgDialogVisible"
      :title="t('inbox.sendDialogTitle')"
      width="520px"
      append-to-body
      destroy-on-close
    >
      <el-form label-position="top">
        <el-form-item :label="t('inbox.recipients')" required>
          <el-select
            v-model="sendMsgForm.userIds"
            multiple
            filterable
            class="w-full"
            :placeholder="t('inbox.recipientsPlaceholder')"
          >
            <el-option
              v-for="u in recipientUsers"
              :key="u.id"
              :label="`${u.displayName || u.username} (@${u.username})`"
              :value="u.id"
            />
          </el-select>
        </el-form-item>
        <el-form-item :label="t('inbox.category')">
          <el-select v-model="sendMsgForm.category" class="w-full">
            <el-option
              v-for="cat in MESSAGE_CATEGORIES"
              :key="cat"
              :label="formatMessageCategory(cat)"
              :value="cat"
            />
          </el-select>
        </el-form-item>
        <el-form-item :label="t('inbox.messageTitle')" required>
          <el-input v-model="sendMsgForm.title" maxlength="120" />
        </el-form-item>
        <el-form-item :label="t('inbox.messageContent')" required>
          <el-input v-model="sendMsgForm.content" type="textarea" :rows="4" maxlength="1000" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="sendMsgDialogVisible = false">{{ t('common.cancel') }}</el-button>
        <el-button type="primary" :loading="sendMsgSubmitting" @click="handleSendMessage">
          <Send class="w-3.5 h-3.5 mr-1.5" />
          {{ t('inbox.sendNow') }}
        </el-button>
      </template>
    </el-dialog>

    <!-- Cmd+K / Ctrl+K Global Command Palette -->
    <el-dialog v-model="cmdDialogVisible" :title="t('layout.quickSearch')" width="520px" append-to-body destroy-on-close>
      <div class="space-y-3">
        <el-input
          v-model="cmdQuery"
          :placeholder="t('layout.quickSearchPlaceholder')"
          clearable
          autofocus
        >
          <template #prefix>
            <Search class="w-4 h-4" />
          </template>
        </el-input>
        <div class="max-h-72 overflow-y-auto divide-y" style="border-color: var(--bf-border-subtle);">
          <button
            v-for="item in flatSearchMenus"
            :key="item.path"
            type="button"
            class="w-full px-3 py-2.5 flex items-center justify-between text-left hover:opacity-80 cursor-pointer"
            @click="jumpFromPalette(item.path)"
          >
            <div>
              <div class="text-sm font-medium" style="color: var(--bf-text-primary);">{{ item.label }}</div>
              <div class="text-[11px] font-mono" style="color: var(--bf-text-muted);">{{ item.path }}</div>
            </div>
            <el-tag size="small" effect="plain">{{ item.group }}</el-tag>
          </button>
        </div>
      </div>
    </el-dialog>

    <!-- Personal Profile & Change Password Dialog -->
    <el-dialog v-model="accountDialogVisible" :title="t('account.dialogTitle')" width="460px" append-to-body destroy-on-close>
      <el-tabs v-model="accountTab">
        <el-tab-pane :label="t('account.profileTab')" name="profile">
          <el-form v-loading="profileLoadingEmail" label-position="top" class="pt-2">
            <el-form-item :label="t('users.displayName')">
              <el-input v-model="profileForm.displayName" />
            </el-form-item>
            <el-form-item :label="t('users.email')">
              <el-input
                v-model="profileForm.email"
                :placeholder="
                  profileMaskedHint
                    ? t('users.maskedEmailPlaceholder', { masked: profileMaskedHint })
                    : t('users.emailPlaceholder')
                "
              />
            </el-form-item>
          </el-form>
          <div class="flex justify-end gap-2 mt-4">
            <el-button @click="accountDialogVisible = false">{{ t('common.cancel') }}</el-button>
            <el-button type="primary" :loading="accountSaving" @click="handleSaveProfile">
              {{ t('common.save') }}
            </el-button>
          </div>
        </el-tab-pane>

        <el-tab-pane :label="t('account.passwordTab')" name="password">
          <el-form label-position="top" class="pt-2">
            <el-form-item :label="t('account.currentPassword')">
              <el-input v-model="passwordForm.currentPassword" type="password" show-password />
            </el-form-item>
            <el-form-item :label="t('account.newPassword')">
              <el-input v-model="passwordForm.newPassword" type="password" show-password />
            </el-form-item>
            <el-form-item :label="t('account.confirmPassword')">
              <el-input v-model="passwordForm.confirmPassword" type="password" show-password />
            </el-form-item>
          </el-form>
          <div class="flex justify-end gap-2 mt-4">
            <el-button @click="accountDialogVisible = false">{{ t('common.cancel') }}</el-button>
            <el-button type="primary" :loading="accountSaving" @click="handleChangePassword">
              {{ t('common.confirm') }}
            </el-button>
          </div>
        </el-tab-pane>
      </el-tabs>
    </el-dialog>
  </div>
</template>
