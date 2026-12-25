import { delay, http, type HttpHandler } from 'msw';
import {
  createSseResponse,
  createSubpathAssetHandlers,
  detectPromptInjection,
  fail,
  maskPiiText,
  nowIso,
  ok,
  paginate,
} from '../helpers';
import { getDemoState } from '../state';

const API = '/api/v1';

function resolveCurrentAccount() {
  const s = getDemoState();
  return s.accounts.find((a) => a.username === s.currentUsername) || s.accounts[0];
}

function nextId(): number {
  const s = getDemoState();
  s.nextId += 1;
  return s.nextId;
}

function getQuery(request: Request): URLSearchParams {
  return new URL(request.url).searchParams;
}

async function readJson<T = Record<string, unknown>>(request: Request): Promise<T> {
  try {
    return (await request.json()) as T;
  } catch {
    return {} as T;
  }
}

export function createCoreHandlers(): HttpHandler[] {
  return [
    ...createSubpathAssetHandlers(),

    // =========================================================================
    // 1. Public Meta & Authentication
    // =========================================================================
    http.get(`${API}/public/meta`, () =>
      ok({
        brandName: 'BootFather',
        version: '1.2.8',
        specVersion: '1.2.0',
        telemetryEnabled: false,
        multiTenantEnabled: true,
        virtualThreadsEnabled: true,
        databaseVendor: 'PostgreSQL 17 / MySQL 8 (Static Demo)',
        staticDemoMode: true,
      }),
    ),

    http.get(`${API}/public/tenants/options`, () => {
      const s = getDemoState();
      return ok(s.tenants.map((t) => ({ id: t.id, tenantCode: t.tenantCode, tenantName: t.tenantName })));
    }),

    http.get(`${API}/public/social/providers`, () => {
      const s = getDemoState();
      return ok(
        s.socialProviders.map((p) => ({
          providerCode: p.providerCode,
          displayName: p.displayName,
          enabled: p.enabled,
          configured: p.configured,
        })),
      );
    }),

    http.get(`${API}/auth/captcha`, () =>
      ok({
        enabled: false,
        captchaId: 'demo-captcha',
        imageBase64: '',
        expiresInSeconds: 300,
      }),
    ),

    http.post(`${API}/auth/login`, async ({ request }) => {
      await delay(120);
      const body = await readJson<{ username?: string; tenantId?: number | string }>(request);
      const s = getDemoState();
      const matched =
        s.accounts.find((a) => a.username === (body.username || '').trim()) || s.accounts[0];
      s.currentUsername = matched.username;
      const subject = {
        ...matched.subject,
        ...(body.tenantId !== undefined && Number.isFinite(Number(body.tenantId))
          ? { tenantId: Number(body.tenantId) }
          : {}),
      };
      return ok({
        accessToken: `bf-static-demo-token-${matched.username}-${Date.now()}`,
        expiresInSeconds: 86400,
        subject,
      });
    }),

    http.post(`${API}/auth/refresh`, () => {
      const acc = resolveCurrentAccount();
      return ok({
        accessToken: `bf-static-demo-token-${acc.username}-${Date.now()}`,
        expiresInSeconds: 86400,
        subject: acc.subject,
      });
    }),

    http.post(`${API}/auth/logout`, () => ok(null)),

    http.get(`${API}/auth/me`, () => ok(resolveCurrentAccount().subject)),

    http.put(`${API}/auth/profile`, async ({ request }) => {
      const body = await readJson<{ displayName?: string; email?: string }>(request);
      const acc = resolveCurrentAccount();
      if (body.displayName) acc.subject.displayName = body.displayName;
      if (body.email) acc.subject.email = body.email;
      return ok(acc.subject);
    }),

    http.put(`${API}/auth/password`, () => ok(null, '演示环境密码修改校验通过')),

    http.get(`${API}/auth/sessions`, () => ok(getDemoState().onlineSessions)),
    http.post(`${API}/auth/sessions/:userId/kick`, ({ params }) => {
      const s = getDemoState();
      const targetId = Number(params.userId);
      s.onlineSessions = s.onlineSessions.filter((item) => item.userId !== targetId);
      return ok(null);
    }),

    http.get(`${API}/system/permissions/my-routes`, () => ok(getDemoState().menuTree)),

    // =========================================================================
    // 2. System IAM (Users / Roles / Permissions / Departments / Positions / Audits)
    // =========================================================================
    http.get(`${API}/system/users`, ({ request }) => {
      const q = getQuery(request);
      const keyword = (q.get('keyword') || '').trim().toLowerCase();
      const deptId = q.get('departmentId') ? Number(q.get('departmentId')) : null;
      let items = getDemoState().users;
      if (keyword) {
        items = items.filter(
          (u) =>
            u.username.toLowerCase().includes(keyword) ||
            u.displayName.toLowerCase().includes(keyword),
        );
      }
      if (deptId) {
        items = items.filter((u) => u.departmentId === deptId);
      }
      return ok(paginate(items, Number(q.get('page')), Number(q.get('pageSize'))));
    }),

    http.post(`${API}/system/users`, async ({ request }) => {
      const body = await readJson<Record<string, unknown>>(request);
      const s = getDemoState();
      const created = {
        id: nextId(),
        username: String(body.username || `user_${s.nextId}`),
        displayName: String(body.displayName || '新成员'),
        email: body.email ? String(body.email) : null,
        phoneMasked: body.phone ? `${String(body.phone).slice(0, 3)}****${String(body.phone).slice(-4)}` : null,
        departmentId: body.departmentId ? Number(body.departmentId) : 101,
        departmentName: 'AI 平台研发中心',
        status: (body.status as 'ACTIVE' | 'DISABLED') || 'ACTIVE',
        roleIds: Array.isArray(body.roleIds) ? (body.roleIds as number[]) : [201],
        positionIds: Array.isArray(body.positionIds) ? (body.positionIds as number[]) : [],
        createdAt: nowIso(),
      };
      s.users.unshift(created);
      return ok(created);
    }),

    http.put(`${API}/system/users/:id`, async ({ params, request }) => {
      const body = await readJson<Record<string, unknown>>(request);
      const s = getDemoState();
      const target = s.users.find((u) => u.id === Number(params.id));
      if (!target) return fail('NOT_FOUND', '用户不存在', 404);
      Object.assign(target, {
        displayName: body.displayName ?? target.displayName,
        email: body.email ?? target.email,
        status: body.status ?? target.status,
        departmentId: body.departmentId ?? target.departmentId,
        roleIds: body.roleIds ?? target.roleIds,
      });
      return ok(target);
    }),

    http.delete(`${API}/system/users/:id`, ({ params }) => {
      const s = getDemoState();
      const id = Number(params.id);
      if (id <= 3) return fail('DEMO_PROTECTED', '演示环境禁止删除内置种子账号', 403);
      s.users = s.users.filter((u) => u.id !== id);
      return ok(null);
    }),

    http.put(`${API}/system/users/:id/reset-password`, () => ok(null)),

    http.get(`${API}/system/roles`, () => ok(getDemoState().roles)),
    http.post(`${API}/system/roles`, async ({ request }) => {
      const body = await readJson<Record<string, unknown>>(request);
      const s = getDemoState();
      const item = {
        id: nextId(),
        roleCode: String(body.roleCode || `ROLE_${s.nextId}`),
        roleName: String(body.roleName || '自定义角色'),
        dataScope: (body.dataScope as 'DEPT_ONLY') || 'DEPT_ONLY',
        status: 'ACTIVE' as const,
        description: String(body.description || ''),
        permissionIds: Array.isArray(body.permissionIds) ? (body.permissionIds as number[]) : [],
      };
      s.roles.push(item);
      return ok(item);
    }),
    http.put(`${API}/system/roles/:id`, async ({ params, request }) => {
      const body = await readJson<Record<string, unknown>>(request);
      const target = getDemoState().roles.find((r) => r.id === Number(params.id));
      if (!target) return fail('NOT_FOUND', '角色不存在', 404);
      Object.assign(target, body);
      return ok(target);
    }),
    http.delete(`${API}/system/roles/:id`, ({ params }) => {
      const s = getDemoState();
      s.roles = s.roles.filter((r) => r.id !== Number(params.id));
      return ok(null);
    }),

    http.get(`${API}/system/permissions`, () => ok(getDemoState().menuTree)),
    http.get(`${API}/system/departments`, () => ok(getDemoState().departments)),
    http.get(`${API}/system/positions`, () => ok(getDemoState().positions)),
    http.post(`${API}/system/positions`, async ({ request }) => {
      const body = await readJson<Record<string, unknown>>(request);
      const item = {
        id: nextId(),
        positionCode: String(body.positionCode || 'POS_NEW'),
        positionName: String(body.positionName || '新岗位'),
        gradeCode: String(body.gradeCode || 'P7'),
        sortOrder: Number(body.sortOrder || 10),
        status: 'ACTIVE',
        remark: String(body.remark || ''),
        createdAt: nowIso(),
      };
      getDemoState().positions.push(item);
      return ok(item);
    }),
    http.delete(`${API}/system/positions/:id`, ({ params }) => {
      const s = getDemoState();
      s.positions = s.positions.filter((p) => p.id !== Number(params.id));
      return ok(null);
    }),

    http.get(`${API}/system/audits/operations`, ({ request }) => {
      const q = getQuery(request);
      return ok(
        paginate(
          [
            { id: 1, traceId: 'op-1001', username: 'admin', moduleName: 'AI 网关', actionName: '更新 DeepSeek 路由优先级', requestMethod: 'PUT', requestPath: '/api/v1/ai/providers/800', clientIp: '10.0.1.18', status: 'SUCCESS', durationMs: 24, createdAt: '2026-12-25 10:15:00' },
            { id: 2, traceId: 'op-1002', username: 'lead', moduleName: '知识库 RAG', actionName: '上传部门架构手册并向量化', requestMethod: 'POST', requestPath: '/api/v1/rag/kbs/7002/documents/text', clientIp: '10.0.1.42', status: 'SUCCESS', durationMs: 186, createdAt: '2026-12-25 09:50:00' },
          ],
          Number(q.get('page')),
          Number(q.get('pageSize')),
        ),
      );
    }),
    http.get(`${API}/system/audits/logins`, ({ request }) => {
      const q = getQuery(request);
      return ok(
        paginate(
          [
            { id: 1, username: 'admin', clientIp: '127.0.0.1', deviceType: 'WEB', status: 'SUCCESS', message: '登录成功（离线演示沙箱）', createdAt: nowIso() },
            { id: 2, username: 'lead', clientIp: '10.0.1.42', deviceType: 'WEB', status: 'SUCCESS', message: '登录成功', createdAt: '2026-12-25 09:10:00' },
          ],
          Number(q.get('page')),
          Number(q.get('pageSize')),
        ),
      );
    }),

    // =========================================================================
    // 3. Tenants & Infrastructure
    // =========================================================================
    http.get(`${API}/tenants`, ({ request }) => {
      const q = getQuery(request);
      return ok(paginate(getDemoState().tenants, Number(q.get('page')), Number(q.get('pageSize'))));
    }),
    http.post(`${API}/tenants`, async ({ request }) => {
      const body = await readJson<Record<string, unknown>>(request);
      const item = {
        id: nextId(),
        tenantCode: String(body.tenantCode || 'NEW_TENANT'),
        tenantName: String(body.tenantName || '演示新企业租户'),
        contactName: String(body.contactName || '负责人'),
        contactPhone: String(body.contactPhone || '138****0000'),
        status: 'ACTIVE',
        packageTier: String(body.packageTier || 'PRO'),
        maxUsers: Number(body.maxUsers || 100),
        expireAt: '2028-12-31 23:59:59',
        createdAt: nowIso(),
      };
      getDemoState().tenants.unshift(item);
      return ok(item);
    }),
    http.get(`${API}/tenants/packages`, () => ok(getDemoState().tenantPackages)),

    http.get(`${API}/infra/dicts/types`, () => ok(getDemoState().dictTypes)),
    http.get(`${API}/infra/dicts/items`, ({ request }) => {
      const code = getQuery(request).get('dictCode');
      const items = getDemoState().dictItems;
      return ok(code ? items.filter((i) => i.dictCode === code) : items);
    }),
    http.get(`${API}/infra/params`, ({ request }) => {
      const q = getQuery(request);
      return ok(paginate(getDemoState().params, Number(q.get('page')), Number(q.get('pageSize'))));
    }),
    http.put(`${API}/infra/params/:id`, async ({ params, request }) => {
      const body = await readJson<Record<string, unknown>>(request);
      const target = getDemoState().params.find((p) => p.id === Number(params.id));
      if (!target) return fail('NOT_FOUND', '参数不存在', 404);
      Object.assign(target, body, { updatedAt: nowIso() });
      return ok(target);
    }),
    http.get(`${API}/infra/files`, ({ request }) => {
      const q = getQuery(request);
      return ok(paginate(getDemoState().files, Number(q.get('page')), Number(q.get('pageSize'))));
    }),
    http.get(`${API}/infra/storage-configs`, () => ok(getDemoState().storageConfigs)),
    http.post(`${API}/infra/storage-configs/:id/test`, () =>
      ok({ reachable: true, providerType: 'S3_COMPATIBLE', latencyMs: 38, message: '静态沙箱连通性探针通过' }),
    ),
    http.get(`${API}/infra/notices`, ({ request }) => {
      const q = getQuery(request);
      return ok(paginate(getDemoState().notices, Number(q.get('page')), Number(q.get('pageSize'))));
    }),
    http.get(`${API}/infra/notices/stream`, () =>
      createSseResponse([{ event: 'connected', data: { status: 'connected', mode: 'static-demo' } }]),
    ),
    http.get(`${API}/infra/messages/my`, ({ request }) => {
      const q = getQuery(request);
      return ok(paginate(getDemoState().inboxMessages, Number(q.get('page')), Number(q.get('pageSize'))));
    }),
    http.get(`${API}/infra/messages/unread-count`, () =>
      ok({ unreadCount: getDemoState().inboxMessages.filter((m) => !m.read).length }),
    ),
    http.post(`${API}/infra/messages/read-all`, () => {
      getDemoState().inboxMessages.forEach((m) => {
        m.read = true;
      });
      return ok(null);
    }),
    http.get(`${API}/infra/jobs`, () => ok(getDemoState().jobs)),
    http.post(`${API}/infra/jobs/:id/run-once`, () => ok({ executed: true, durationMs: 42 })),
    http.get(`${API}/infra/sensitive-words`, () => ok(getDemoState().sensitiveWords)),
    http.post(`${API}/infra/sensitive-words/check`, async ({ request }) => {
      const body = await readJson<{ text?: string }>(request);
      const text = body.text || '';
      const matched = getDemoState().sensitiveWords.filter((w) => text.includes(w.word));
      let sanitized = text;
      matched.forEach((w) => {
        sanitized = sanitized.replaceAll(w.word, w.replacement || '***');
      });
      return ok({
        matchedWords: matched.map((m) => m.word),
        blockAction: matched.some((m) => m.actionType === 'BLOCK'),
        sanitized,
      });
    }),
    http.get(`${API}/infra/notify-logs`, ({ request }) => {
      const q = getQuery(request);
      return ok(paginate(getDemoState().notifyLogs, Number(q.get('page')), Number(q.get('pageSize'))));
    }),
    http.get(`${API}/infra/monitor/server`, () => ok(getDemoState().serverMetrics)),
    http.get(`${API}/infra/monitor/cache`, () => ok(getDemoState().cacheStats)),
    http.get(`${API}/infra/monitor/performance`, () => ok(getDemoState().perfSnapshot)),

    // =========================================================================
    // 4. Enterprise AI Gateway, Streaming SSE Chat, PII Masking & Governance
    // =========================================================================
    http.get(`${API}/ai/providers`, () => ok(getDemoState().providers)),
    http.get(`${API}/ai/models`, () =>
      ok(
        getDemoState().providers
          .filter((p) => p.enabled)
          .map((p) => ({
            providerCode: p.providerCode,
            providerName: p.providerName,
            providerType: p.providerType,
            defaultModel: p.defaultModel,
            priority: p.priority,
          })),
      ),
    ),
    http.post(`${API}/ai/providers/:id/test`, ({ params }) => {
      const p = getDemoState().providers.find((x) => String(x.id) === String(params.id)) || getDemoState().providers[0];
      return ok({
        providerId: p.id,
        providerCode: p.providerCode,
        providerType: p.providerType,
        modelName: p.defaultModel,
        reachable: true,
        status: 'UP',
        latencyMs: 112,
        replyPreview: 'BootFather Static Demo: Provider connectivity verified.',
        message: '通道探测成功（MSW v2 离线仿真模式）',
      });
    }),

    http.get(`${API}/ai/conversations`, () => ok(getDemoState().conversations)),
    http.post(`${API}/ai/conversations`, async ({ request }) => {
      const body = await readJson<{ title?: string; providerCode?: string; modelName?: string }>(request);
      const id = nextId();
      const conv = {
        id,
        title: body.title || '新对话会话',
        providerCode: body.providerCode || 'deepseek-primary',
        modelName: body.modelName || 'deepseek-chat',
        messageCount: 0,
        updatedAt: nowIso(),
      };
      const s = getDemoState();
      s.conversations.unshift(conv);
      s.messagesByConv[String(id)] = [];
      return ok(conv);
    }),
    http.get(`${API}/ai/conversations/:id/messages`, ({ params }) =>
      ok(getDemoState().messagesByConv[String(params.id)] || []),
    ),
    http.delete(`${API}/ai/conversations/:id`, ({ params }) => {
      const s = getDemoState();
      s.conversations = s.conversations.filter((c) => String(c.id) !== String(params.id));
      delete s.messagesByConv[String(params.id)];
      return ok(null);
    }),

    http.post(`${API}/ai/chat/stream`, async ({ request }) => {
      const body = await readJson<{ conversationId?: number | string; prompt?: string; providerCode?: string; modelName?: string }>(request);
      const s = getDemoState();
      const prompt = body.prompt || '';
      const convId = body.conversationId ?? s.conversations[0]?.id ?? 5001;
      const providerCode = body.providerCode || 'deepseek-primary';
      const modelName = body.modelName || 'deepseek-chat';

      if (detectPromptInjection(prompt)) {
        s.aiEvents.unshift({
          id: nextId(),
          traceId: `tr-${s.nextId}`,
          conversationId: convId,
          username: s.currentUsername,
          departmentId: resolveCurrentAccount().subject.departmentId,
          providerCode,
          modelName,
          sanitizedInput: prompt,
          guardSummary: 'PROMPT_INJECTION_BLOCKED',
          piiRedactedCount: 0,
          promptTokens: 28,
          completionTokens: 0,
          totalTokens: 28,
          latencyMs: 12,
          status: 'BLOCKED',
          errorMessage: '触发 Prompt 注入防护拦截',
          fallbackUsed: false,
          createdAt: nowIso(),
        });
        return createSseResponse([
          {
            event: 'blocked',
            data: {
              code: 'AI_PROMPT_INJECTION',
              message: '检测到潜在越狱或系统提示词套取指令，已被 BootFather AI 安全护栏拦截并记录审计账本。',
            },
            delayMs: 60,
          },
        ]);
      }

      const { sanitized, redactedCount } = maskPiiText(prompt);
      const answerChunks = [
        redactedCount > 0
          ? `> 已触发 **出站 PII 隐私自动脱敏网关**：自动掩码 ${redactedCount} 处敏感隐私字段后再进入推理链路。\n\n`
          : '',
        `收到你的问题：「${sanitized}」\n\n`,
        '这是通过 **MSW v2 + 标准 Web ReadableStream** 在浏览器网络层实时生成的 SSE 流式响应，无需后端和付费大模型 Key 即可完整体验 BootFather 的企业级 AI 治理流水线：\n',
        '1. **唯一 AI 防腐层（ACL）**：彻底隔离 Spring AI 2.1 与业务代码，支持 DeepSeek、通义千问、智谱 GLM 与内网 Ollama 主备容灾；\n',
        '2. **零静默遥测审计**：本次交互的脱敏入参、Token 估算与响应耗时均已同步写入左侧「AI 审计与配额」账本。',
      ].filter(Boolean);

      const fullContent = answerChunks.join('');
      const eventLogId = nextId();
      const reply = {
        conversationId: convId,
        content: fullContent,
        reasoningContent: '1. 校验 Sa-Token 会话与部门 Token 配额；2. 执行出站 PII 正则脱敏与注入扫描；3. 经由 AI 防腐层流式返回回答并记账。',
        providerCode,
        modelName,
        promptTokens: Math.max(32, sanitized.length * 2),
        completionTokens: 168,
        totalTokens: Math.max(32, sanitized.length * 2) + 168,
        latencyMs: 420,
        piiRedactedCount: redactedCount,
        eventLogId,
        fallbackUsed: false,
        guardSummary: redactedCount > 0 ? `PII_MASKED(${redactedCount})` : 'PASS',
        traceId: `tr-${eventLogId}`,
      };

      const bucket = s.messagesByConv[String(convId)] || (s.messagesByConv[String(convId)] = []);
      bucket.push(
        { id: nextId(), conversationId: convId, role: 'user', content: sanitized, piiRedactedCount: redactedCount, createdAt: nowIso() },
        { id: nextId(), conversationId: convId, role: 'assistant', content: fullContent, reasoningContent: reply.reasoningContent, providerCode, modelName, totalTokens: reply.totalTokens, piiRedactedCount: redactedCount, latencyMs: reply.latencyMs, eventLogId, fallbackUsed: false, createdAt: nowIso() },
      );
      s.aiEvents.unshift({
        id: eventLogId,
        traceId: reply.traceId,
        conversationId: convId,
        username: s.currentUsername,
        departmentId: resolveCurrentAccount().subject.departmentId,
        providerCode,
        modelName,
        sanitizedInput: sanitized,
        modelOutput: fullContent.slice(0, 120),
        guardSummary: reply.guardSummary,
        piiRedactedCount: redactedCount,
        promptTokens: reply.promptTokens,
        completionTokens: reply.completionTokens,
        totalTokens: reply.totalTokens,
        latencyMs: reply.latencyMs,
        status: 'SUCCESS',
        fallbackUsed: false,
        createdAt: nowIso(),
      });

      return createSseResponse([
        { event: 'reasoning', data: { reasoning: reply.reasoningContent }, delayMs: 40 },
        ...answerChunks.map((chunk) => ({ event: 'delta', data: { delta: chunk }, delayMs: 55 })),
        { event: 'done', data: reply, delayMs: 30 },
      ]);
    }),

    http.get(`${API}/ai/events`, ({ request }) => {
      const q = getQuery(request);
      return ok(paginate(getDemoState().aiEvents, Number(q.get('page')), Number(q.get('pageSize'))));
    }),
    http.get(`${API}/ai/quotas`, () => ok(getDemoState().quotas)),
    http.get(`${API}/ai/usage/summary`, () => ok(getDemoState().usageSummary)),
    http.get(`${API}/ai/usage/trend`, () => ok(getDemoState().usageTrend)),

    // =========================================================================
    // 5. Permission-Aware RAG Knowledge Base
    // =========================================================================
    http.get(`${API}/rag/kbs`, () => ok(getDemoState().kbs)),
    http.post(`${API}/rag/kbs`, async ({ request }) => {
      const body = await readJson<Record<string, unknown>>(request);
      const item = {
        id: nextId(),
        kbCode: String(body.kbCode || `KB_${Date.now()}`),
        kbName: String(body.kbName || '新建企业知识库'),
        description: String(body.description || ''),
        departmentId: body.departmentId ? Number(body.departmentId) : 100,
        visibilityScope: String(body.visibilityScope || 'PUBLIC'),
        allowedRoles: body.allowedRoles ? String(body.allowedRoles).split(',') : [],
        chunkSize: Number(body.chunkSize || 500),
        chunkOverlap: Number(body.chunkOverlap || 80),
        documentCount: 0,
        chunkCount: 0,
        status: 'ACTIVE',
        createdAt: nowIso(),
      };
      getDemoState().kbs.unshift(item);
      return ok(item);
    }),
    http.get(`${API}/rag/kbs/:kbId/documents`, ({ params }) =>
      ok(getDemoState().ragDocs.filter((d) => d.kbId === Number(params.kbId))),
    ),
    http.post(`${API}/rag/search`, async ({ request }) => {
      const body = await readJson<{ query?: string }>(request);
      const hits = [
        { index: 1, chunkId: 7201, documentId: 7101, documentTitle: 'BootFather 双库与国产信创部署手册.md', kbId: 7001, chunkIndex: 2, departmentId: 100, visibilityScope: 'PUBLIC', snippet: '默认 MySQL 8 零运维余弦检索起步，文档量增长后一键切换 PostgreSQL pgvector HNSW 索引。', score: 0.92 },
        { index: 2, chunkId: 7202, documentId: 7102, documentTitle: '企业 AI 出站脱敏与零静默遥测合规白皮书.pdf', kbId: 7001, chunkIndex: 4, departmentId: 100, visibilityScope: 'PUBLIC', snippet: '所有 AI 请求在出站前自动掩码手机号、身份证号和邮箱，并将全量审计事件落库于企业自有库。', score: 0.87 },
      ];
      return ok({ hits, vectorEngine: body.query ? 'PGVECTOR_NATIVE (Static Demo)' : 'JDBC_COSINE' });
    }),
    http.post(`${API}/rag/query/stream`, async ({ request }) => {
      const body = await readJson<{ question?: string }>(request);
      const citations = [
        { index: 1, chunkId: 7201, documentId: 7101, documentTitle: 'BootFather 双库与国产信创部署手册.md', kbId: 7001, visibilityScope: 'PUBLIC', snippet: '支持 MySQL 8 与 PostgreSQL pgvector 双原生，兼容达梦 DM8 与人大金仓。', score: 0.93 },
      ];
      const text = `根据权限感知知识库检索结果[1]，针对「${body.question || '系统能力'}」：\nBootFather 在向量查询阶段自动注入当前用户的租户与部门可见性条件，仅召回已授权切片并附带原文溯源编号。`;
      return createSseResponse([
        { event: 'citations', data: { citations, retrievedCount: citations.length, vectorEngine: 'PGVECTOR_NATIVE' }, delayMs: 40 },
        { event: 'delta', data: { delta: text }, delayMs: 60 },
        { event: 'done', data: { content: text, providerCode: 'deepseek-primary', modelName: 'deepseek-chat', retrievedCount: 1, vectorEngine: 'PGVECTOR_NATIVE' }, delayMs: 30 },
      ]);
    }),

    // =========================================================================
    // 6. Controlled MCP, Agent Workflows, LowCode & Codegen
    // =========================================================================
    http.get(`${API}/ai/mcp/tools`, () => ok(getDemoState().mcpTools)),
    http.post(`${API}/ai/mcp/tools/:toolName/invoke`, async ({ params }) => {
      await delay(80);
      const name = String(params.toolName);
      if (name === 'suspend_tenant_account') {
        return ok({ toolName: name, success: true, output: { status: 'PAUSED_FOR_APPROVAL', workflowInstanceNo: 'WF-20261225-001', message: '高危写操作已挂起并推送至人工审批流' }, latencyMs: 64 });
      }
      return ok({ toolName: name, success: true, output: { departmentId: 101, dailyUsedPercent: 26.4, status: 'HEALTHY' }, latencyMs: 42 });
    }),
    http.get(`${API}/ai/mcp/servers`, () => ok(getDemoState().mcpServers)),
    http.get(`${API}/ai/workflows`, () => ok(getDemoState().agentWorkflows)),
    http.get(`${API}/ai/workflows/runs`, () => ok(getDemoState().agentWorkflowRuns)),
    http.post(`${API}/ai/workflows/runs/:runId/resume`, ({ params }) => {
      const run = getDemoState().agentWorkflowRuns.find((r) => (r as unknown as { runId: string }).runId === String(params.runId));
      if (run) {
        Object.assign(run, { status: 'COMPLETED', currentNode: 'execute', stepsExecuted: 4, outputSummary: '人工复核通过，工作流已断点恢复并执行完成' });
      }
      return ok(run || { runId: params.runId, status: 'COMPLETED' });
    }),

    http.get(`${API}/lowcode/forms`, () => ok(getDemoState().lowcodeForms)),
    http.get(`${API}/lowcode/forms/:id/submissions`, ({ request }) => {
      const q = getQuery(request);
      return ok(paginate(getDemoState().formSubmissions, Number(q.get('page')), Number(q.get('pageSize'))));
    }),
    http.post(`${API}/lowcode/forms/ai-generate`, async ({ request }) => {
      const body = await readJson<{ requirement?: string }>(request);
      return ok({
        formCode: `AI_FORM_${Date.now().toString().slice(-4)}`,
        formName: `${(body.requirement || '业务收集').slice(0, 12)}动态表`,
        description: `基于自然语言需求自动生成的标准表单 Schema`,
        fields: [
          { fieldKey: 'applicantName', label: '申请人姓名', fieldType: 'TEXT', required: true },
          { fieldKey: 'department', label: '所属部门', fieldType: 'SELECT', required: true, options: ['研发中心', '市场部', '财务部'] },
          { fieldKey: 'applyDate', label: '期望日期', fieldType: 'DATE', required: true },
          { fieldKey: 'remark', label: '补充说明', fieldType: 'TEXTAREA', required: false },
        ],
      });
    }),

    http.get(`${API}/codegen/tables`, () => ok(getDemoState().dbTables)),
    http.get(`${API}/codegen/blueprints`, () => ok(getDemoState().codegenBlueprints)),
    http.get(`${API}/codegen/blueprints/:id/preview`, () =>
      ok([
        { filePath: 'ContractRecordController.java', language: 'java', content: '@RestController\n@RequestMapping("/api/v1/contracts")\npublic class ContractRecordController {\n    // BootFather 9-file clean-room codegen preview\n}' },
        { filePath: 'ContractRecordView.vue', language: 'vue', content: '<script setup lang="ts">\n// Vue 3.5 + TypeScript + Element Plus\n</script>\n<template><div>Contract Ledger</div></template>' },
      ]),
    ),

    // =========================================================================
    // 7. Five Pluggable Enterprise Modules (Bridge / ChatBI / Pay / Social / Workflow)
    // =========================================================================
    http.get(`${API}/plugins/ai-bridge/connectors`, () => ok(getDemoState().bridgeConnectors)),
    http.post(`${API}/plugins/ai-bridge/connectors/:id/invoke`, async ({ params, request }) => {
      const body = await readJson<{ query?: string }>(request);
      const { sanitized, redactedCount } = maskPiiText(body.query || '');
      const conn = getDemoState().bridgeConnectors.find((c) => c.id === Number(params.id)) || getDemoState().bridgeConnectors[0];
      return ok({
        connectorId: conn.id,
        connectorCode: conn.connectorCode,
        platformType: conn.platformType,
        sanitizedQuery: sanitized,
        piiRedactedCount: redactedCount,
        output: `已通过 [${conn.connectorName}] 完成桥接调用并记录本地审计账本（出站脱敏 ${redactedCount} 处）。`,
        latencyMs: 185,
        simulated: true,
      });
    }),

    http.get(`${API}/plugins/chatbi/policies`, () => ok(getDemoState().chatBiPolicies)),
    http.get(`${API}/plugins/chatbi/history`, () => ok(getDemoState().chatBiHistory)),
    http.post(`${API}/plugins/chatbi/validate-sql`, async ({ request }) => {
      const body = await readJson<{ sql?: string }>(request);
      const sql = (body.sql || '').trim();
      const forbidden = /\b(DELETE|DROP|UPDATE|INSERT|ALTER|TRUNCATE)\b/i.test(sql);
      return ok({
        safe: !forbidden,
        normalizedSql: sql,
        referencedTables: ['bf_pay_order'],
        reason: forbidden ? 'JSqlParser AST 护栏拦截：禁止任何写操作或 DDL 语句' : '只读白名单校验通过',
      });
    }),
    http.post(`${API}/plugins/chatbi/ask`, async ({ request }) => {
      const body = await readJson<{ question?: string; chartType?: string }>(request);
      const question = body.question || '按支付渠道统计成交金额';
      if (/\b(DELETE|DROP|TRUNCATE)\b/i.test(question)) {
        return fail('AI0301', 'ChatBI AST 安全护栏已阻断高危写操作请求', 403);
      }
      const rows = [
        { channel_code: '微信支付', total_yuan: 48200, order_count: 86 },
        { channel_code: '支付宝', total_yuan: 36900, order_count: 54 },
        { channel_code: 'Stripe', total_yuan: 14800, order_count: 19 },
      ];
      return ok({
        question,
        sql: "SELECT channel_code, SUM(amount_cents)/100 AS total_yuan, COUNT(*) AS order_count FROM bf_pay_order WHERE status = 'PAID' GROUP BY channel_code LIMIT 50",
        columns: ['channel_code', 'total_yuan', 'order_count'],
        rows,
        chartType: body.chartType && body.chartType !== 'AUTO' ? body.chartType : 'BAR',
        insight: '微信支付占比 48.2% 位居第一，支付宝与企业对公渠道客单价最高。',
        latencyMs: 136,
        rowCount: rows.length,
      });
    }),

    http.get(`${API}/plugins/pay/orders`, ({ request }) => {
      const q = getQuery(request);
      return ok(paginate(getDemoState().payOrders, Number(q.get('page')), Number(q.get('pageSize'))));
    }),
    http.get(`${API}/plugins/pay/reconcile/summary`, () => {
      const orders = getDemoState().payOrders;
      const paid = orders.filter((o) => o.status === 'PAID');
      const paidCents = paid.reduce((acc, o) => acc + o.amountCents, 0);
      return ok({
        totalOrders: orders.length,
        pendingOrders: orders.filter((o) => o.status === 'PENDING').length,
        paidOrders: paid.length,
        refundedOrders: orders.filter((o) => o.status === 'REFUNDED').length,
        closedOrders: 0,
        paidAmountCents: paidCents,
        refundedAmountCents: 0,
        grossReceivedAmountCents: paidCents,
        verifiedWebhookEvents: paid.length,
        byChannel: [
          { channelCode: 'WECHAT_PAY', totalOrders: 2, paidOrders: 1, refundedOrders: 0, paidAmountCents: 79900, refundedAmountCents: 0 },
          { channelCode: 'ALIPAY', totalOrders: 1, paidOrders: 1, refundedOrders: 0, paidAmountCents: 399900, refundedAmountCents: 0 },
          { channelCode: 'STRIPE', totalOrders: 1, paidOrders: 1, refundedOrders: 0, paidAmountCents: 69900, refundedAmountCents: 0 },
        ],
      });
    }),
    http.post(`${API}/plugins/pay/orders`, async ({ request }) => {
      const body = await readJson<Record<string, unknown>>(request);
      const orderNo = `BF${Date.now()}`;
      const order = {
        id: nextId(),
        orderNo,
        channelCode: String(body.channelCode || 'WECHAT_PAY'),
        productTitle: String(body.productTitle || '沙箱体验商品'),
        amountCents: Number(body.amountCents || 9900),
        currency: 'CNY',
        orderType: String(body.orderType || 'ONE_TIME'),
        status: 'PAID',
        channelTradeNo: `SIM-${orderNo}`,
        paidAt: nowIso(),
        createdAt: nowIso(),
      };
      getDemoState().payOrders.unshift(order);
      return ok({ ...order, simulated: true, qrCodeContent: `weixin://wxpay/demo/${orderNo}` });
    }),

    http.get(`${API}/plugins/social/providers`, () => ok(getDemoState().socialProviders)),
    http.get(`${API}/plugins/social/bindings`, () => ok(getDemoState().socialBindings)),
    http.post(`${API}/plugins/social/bot/notify`, () =>
      ok({ delivered: true, simulated: true, message: '静态演示环境已模拟推送企业群机器人卡片' }),
    ),

    http.get(`${API}/plugins/workflow/definitions`, () => ok(getDemoState().approvalDefs)),
    http.get(`${API}/plugins/workflow/instances`, () => ok(getDemoState().approvalInstances)),
    http.get(`${API}/plugins/workflow/tasks`, () => ok(getDemoState().approvalTasks)),
    http.post(`${API}/plugins/workflow/tasks/:id/approve`, ({ params }) => {
      const s = getDemoState();
      const task = s.approvalTasks.find((t) => t.id === Number(params.id));
      if (task) {
        task.status = 'APPROVED';
        task.decisionComment = '演示管理员已通过复核';
        const inst = s.approvalInstances.find((i) => i.id === task.instanceId);
        if (inst) inst.status = 'APPROVED';
      }
      return ok(task);
    }),

    // Catch-all fallback for any non-critical auxiliary GET endpoint inside static demo mode
    http.get(`${API}/*`, () => ok([])),
    http.post(`${API}/*`, () => ok({ simulated: true })),
    http.put(`${API}/*`, () => ok({ simulated: true })),
    http.delete(`${API}/*`, () => ok(null)),
  ];
}
