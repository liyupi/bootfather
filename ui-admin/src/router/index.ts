import { createRouter, createWebHistory } from 'vue-router';
import { BRAND_CONFIG } from '@/config/brand';
import { i18n } from '@/i18n';
import { useAuthStore } from '@/stores/auth';
import { getStoredToken } from '@/utils/http';

declare module 'vue-router' {
  interface RouteMeta {
    public?: boolean;
    requiresAuth?: boolean;
    titleKey?: string;
    groupKey?: string;
    title?: string;
    permission?: string | string[];
    keepAliveName?: string;
    hideInTabs?: boolean;
  }
}

export const router = createRouter({
  history: createWebHistory(import.meta.env.BASE_URL),
  scrollBehavior: () => ({ top: 0, left: 0 }),
  routes: [
    {
      path: '/login',
      name: 'login',
      component: () => import('@/views/LoginView.vue'),
      meta: { public: true, titleKey: 'auth.loginTitle', hideInTabs: true },
    },
    {
      path: '/auth/social/callback',
      name: 'social-callback',
      component: () => import('@/views/SocialCallbackView.vue'),
      meta: { public: true, titleKey: 'auth.socialCallbackTitle', hideInTabs: true },
    },
    {
      path: '/',
      component: () => import('@/layout/AdminLayout.vue'),
      meta: { requiresAuth: true },
      children: [
        {
          path: '',
          alias: '/overview',
          name: 'overview',
          component: () => import('@/views/OverviewView.vue'),
          meta: { titleKey: 'nav.overview', keepAliveName: 'OverviewView' },
        },
        {
          path: 'system/users',
          name: 'system-users',
          component: () => import('@/views/system/UsersView.vue'),
          meta: {
            titleKey: 'nav.users',
            groupKey: 'nav.systemGroup',
            permission: 'iam:user:read',
            keepAliveName: 'UsersView',
          },
        },
        {
          path: 'system/roles',
          name: 'system-roles',
          component: () => import('@/views/system/RolesView.vue'),
          meta: {
            titleKey: 'nav.roles',
            groupKey: 'nav.systemGroup',
            permission: 'iam:role:read',
            keepAliveName: 'RolesView',
          },
        },
        {
          path: 'system/menus',
          name: 'system-menus',
          component: () => import('@/views/system/MenusView.vue'),
          meta: {
            titleKey: 'nav.menus',
            groupKey: 'nav.systemGroup',
            permission: 'iam:menu:read',
            keepAliveName: 'MenusView',
          },
        },
        {
          path: 'system/departments',
          name: 'system-departments',
          component: () => import('@/views/system/DepartmentsView.vue'),
          meta: {
            titleKey: 'nav.departments',
            groupKey: 'nav.systemGroup',
            permission: 'iam:dept:read',
            keepAliveName: 'DepartmentsView',
          },
        },
        {
          path: 'system/positions',
          name: 'system-positions',
          component: () => import('@/views/system/PositionsView.vue'),
          meta: {
            titleKey: 'nav.positions',
            groupKey: 'nav.systemGroup',
            permission: 'iam:position:read',
            keepAliveName: 'PositionsView',
          },
        },
        {
          path: 'system/audits',
          name: 'system-audits',
          component: () => import('@/views/system/AuditsView.vue'),
          meta: {
            titleKey: 'nav.audits',
            groupKey: 'nav.systemGroup',
            permission: 'iam:audit:read',
            keepAliveName: 'AuditsView',
          },
        },
        {
          path: 'tenants',
          name: 'tenants',
          component: () => import('@/views/tenant/TenantsView.vue'),
          meta: {
            titleKey: 'nav.tenants',
            groupKey: 'nav.infraGroup',
            permission: 'tenant:manage:read',
            keepAliveName: 'TenantsView',
          },
        },
        {
          path: 'infra/dicts',
          name: 'infra-dicts',
          component: () => import('@/views/infra/DictsView.vue'),
          meta: {
            titleKey: 'nav.dicts',
            groupKey: 'nav.infraGroup',
            permission: 'infra:dict:read',
            keepAliveName: 'DictsView',
          },
        },
        {
          path: 'infra/params',
          name: 'infra-params',
          component: () => import('@/views/infra/ParamsView.vue'),
          meta: {
            titleKey: 'nav.params',
            groupKey: 'nav.infraGroup',
            permission: 'infra:param:read',
            keepAliveName: 'ParamsView',
          },
        },
        {
          path: 'infra/files',
          name: 'infra-files',
          component: () => import('@/views/infra/FilesView.vue'),
          meta: {
            titleKey: 'nav.files',
            groupKey: 'nav.infraGroup',
            permission: 'infra:file:read',
            keepAliveName: 'FilesView',
          },
        },
        {
          path: 'infra/notices',
          name: 'infra-notices',
          component: () => import('@/views/infra/NoticesView.vue'),
          meta: {
            titleKey: 'nav.notices',
            groupKey: 'nav.infraGroup',
            permission: 'infra:notice:read',
            keepAliveName: 'NoticesView',
          },
        },
        {
          path: 'infra/jobs',
          name: 'infra-jobs',
          component: () => import('@/views/infra/JobsView.vue'),
          meta: {
            titleKey: 'nav.jobs',
            groupKey: 'nav.infraGroup',
            permission: 'infra:job:read',
            keepAliveName: 'JobsView',
          },
        },
        {
          path: 'infra/monitor',
          name: 'infra-monitor',
          component: () => import('@/views/infra/MonitorView.vue'),
          meta: {
            titleKey: 'nav.monitor',
            groupKey: 'nav.infraGroup',
            permission: 'infra:monitor:read',
            keepAliveName: 'MonitorView',
          },
        },
        {
          path: 'ai/chat',
          name: 'ai-chat',
          component: () => import('@/views/ai/AiChatView.vue'),
          meta: {
            titleKey: 'nav.aiChat',
            groupKey: 'nav.aiGroup',
            permission: 'ai:chat:use',
            keepAliveName: 'AiChatView',
          },
        },
        {
          path: 'ai/models',
          name: 'ai-models',
          component: () => import('@/views/ai/AiModelsView.vue'),
          meta: {
            titleKey: 'nav.aiModels',
            groupKey: 'nav.aiGroup',
            permission: 'ai:provider:read',
            keepAliveName: 'AiModelsView',
          },
        },
        {
          path: 'ai/rag',
          name: 'ai-rag',
          component: () => import('@/views/ai/AiRagView.vue'),
          meta: {
            titleKey: 'nav.aiRag',
            groupKey: 'nav.aiGroup',
            permission: 'ai:rag:read',
            keepAliveName: 'AiRagView',
          },
        },
        {
          path: 'ai/mcp',
          name: 'ai-mcp',
          component: () => import('@/views/ai/AiMcpView.vue'),
          meta: {
            titleKey: 'nav.aiMcp',
            groupKey: 'nav.aiGroup',
            permission: 'ai:mcp:use',
            keepAliveName: 'AiMcpView',
          },
        },
        {
          path: 'ai/workflows',
          name: 'ai-workflows',
          component: () => import('@/views/ai/AiWorkflowsView.vue'),
          meta: {
            titleKey: 'nav.aiWorkflows',
            groupKey: 'nav.aiGroup',
            permission: 'ai:workflow:read',
            keepAliveName: 'AiWorkflowsView',
          },
        },
        {
          path: 'ai/governance',
          name: 'ai-governance',
          component: () => import('@/views/ai/AiGovernanceView.vue'),
          meta: {
            titleKey: 'nav.aiGovernance',
            groupKey: 'nav.aiGroup',
            permission: 'ai:audit:read',
            keepAliveName: 'AiGovernanceView',
          },
        },
        {
          path: 'lowcode/forms',
          name: 'lowcode-forms',
          component: () => import('@/views/lowcode/DynamicFormsView.vue'),
          meta: {
            titleKey: 'nav.lowcodeForms',
            groupKey: 'nav.lowcodeGroup',
            permission: 'lowcode:form:read',
            keepAliveName: 'DynamicFormsView',
          },
        },
        {
          path: 'lowcode/codegen',
          name: 'lowcode-codegen',
          component: () => import('@/views/lowcode/CodegenView.vue'),
          meta: {
            titleKey: 'nav.lowcodeCodegen',
            groupKey: 'nav.lowcodeGroup',
            permission: 'codegen:manage:read',
            keepAliveName: 'CodegenView',
          },
        },
        {
          path: 'plugins/ai-bridge',
          name: 'plugins-ai-bridge',
          component: () => import('@/views/plugins/AiBridgeView.vue'),
          meta: {
            titleKey: 'nav.pluginAiBridge',
            groupKey: 'nav.pluginsGroup',
            permission: 'plugin:aibridge:read',
            keepAliveName: 'AiBridgeView',
          },
        },
        {
          path: 'plugins/chatbi',
          name: 'plugins-chatbi',
          component: () => import('@/views/plugins/ChatBiView.vue'),
          meta: {
            titleKey: 'nav.pluginChatBi',
            groupKey: 'nav.pluginsGroup',
            permission: 'plugin:chatbi:read',
            keepAliveName: 'ChatBiView',
          },
        },
        {
          path: 'plugins/pay',
          name: 'plugins-pay',
          component: () => import('@/views/plugins/PayCenterView.vue'),
          meta: {
            titleKey: 'nav.pluginPay',
            groupKey: 'nav.pluginsGroup',
            permission: 'plugin:pay:read',
            keepAliveName: 'PayCenterView',
          },
        },
        {
          path: 'plugins/social',
          name: 'plugins-social',
          component: () => import('@/views/plugins/SocialSsoView.vue'),
          meta: {
            titleKey: 'nav.pluginSocial',
            groupKey: 'nav.pluginsGroup',
            permission: 'plugin:social:read',
            keepAliveName: 'SocialSsoView',
          },
        },
        {
          path: 'plugins/workflow',
          name: 'plugins-workflow',
          component: () => import('@/views/plugins/ApprovalWorkflowView.vue'),
          meta: {
            titleKey: 'nav.pluginWorkflow',
            groupKey: 'nav.pluginsGroup',
            permission: 'plugin:workflow:read',
            keepAliveName: 'ApprovalWorkflowView',
          },
        },
        {
          path: '403',
          name: 'forbidden',
          component: () => import('@/views/error/ForbiddenView.vue'),
          meta: { titleKey: 'errorPages.forbiddenTitle', hideInTabs: true },
        },
        {
          path: '404',
          name: 'not-found',
          component: () => import('@/views/error/NotFoundView.vue'),
          meta: { titleKey: 'errorPages.notFoundTitle', hideInTabs: true },
        },
      ],
    },
    {
      path: '/:pathMatch(.*)*',
      redirect: '/404',
    },
  ],
});

/**
 * 过滤开放重定向风险：仅接受站内相对路径。
 */
export function sanitizeRedirectPath(raw: unknown): string {
  if (typeof raw !== 'string') {
    return '/';
  }
  const trimmed = raw.trim();
  if (
    !trimmed.startsWith('/') ||
    trimmed.startsWith('//') ||
    trimmed.includes('\\') ||
    trimmed.startsWith('/login') ||
    trimmed.startsWith('/auth/social/callback')
  ) {
    return '/';
  }
  return trimmed;
}

router.beforeEach(async (to) => {
  const authStore = useAuthStore();
  const storedToken = getStoredToken();

  // 无有效访问令牌时绝不触发 /auth/me 或 /system/permissions/my-routes，避免登录页出现 401 控制台噪音
  if (!storedToken) {
    if (authStore.token || authStore.subject || authStore.hydrated) {
      authStore.clearSession();
    }
    if (to.meta.public) {
      return true;
    }
    return {
      path: '/login',
      query: to.fullPath !== '/' ? { redirect: to.fullPath } : undefined,
    };
  }

  if (to.meta.public) {
    // OAuth2 回调页必须放行执行授权码换取，不直接跳回首页
    if (to.path === '/auth/social/callback') {
      return true;
    }
    // 仅当当前内存会话已确认水合有效时才自动跳离登录页，避免陈旧缓存令牌在 /login 首屏产生 401 探测
    if (authStore.hydrated && authStore.subject) {
      return sanitizeRedirectPath(to.query.redirect);
    }
    return true;
  }

  if (!authStore.token) {
    authStore.token = storedToken;
  }

  if (!authStore.isAuthenticated) {
    return {
      path: '/login',
      query: to.fullPath !== '/' ? { redirect: to.fullPath } : undefined,
    };
  }

  if (!authStore.hydrated) {
    const valid = await authStore.hydrate();
    if (!valid) {
      return {
        path: '/login',
        query: to.fullPath !== '/' ? { redirect: to.fullPath } : undefined,
      };
    }
  }

  // 路由级细粒度权限守卫：越权直达无权限页面时统一跳转 /403
  if (to.meta.permission && !authStore.hasPermission(to.meta.permission)) {
    return { path: '/403' };
  }

  return true;
});

/**
 * 按当前路由元信息与活跃语言同步浏览器标签页标题。
 */
export function syncDocumentTitle(targetRoute = router.currentRoute.value): void {
  const translated =
    typeof targetRoute?.meta?.titleKey === 'string'
      ? i18n.global.t(targetRoute.meta.titleKey)
      : typeof targetRoute?.meta?.title === 'string'
        ? targetRoute.meta.title
        : '';
  document.title = translated ? `${translated} · ${BRAND_CONFIG.name}` : BRAND_CONFIG.name;
}

router.afterEach((to) => {
  syncDocumentTitle(to);
});
