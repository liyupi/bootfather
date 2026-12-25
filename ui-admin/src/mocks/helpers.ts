import { bypass, HttpResponse, http, type HttpHandler } from 'msw';

export interface SseEventSpec {
  event: string;
  data: unknown;
  delayMs?: number;
}

let traceSeq = 1000;

export function nextTraceId(): string {
  traceSeq += 1;
  return `bf-demo-${Date.now().toString(36)}-${traceSeq}`;
}

export function nowIso(): string {
  return new Date().toISOString().replace('T', ' ').slice(0, 19);
}

export function ok<T>(data: T, message = 'OK'): Response {
  return HttpResponse.json({
    code: '0',
    message,
    data,
    traceId: nextTraceId(),
    timestamp: new Date().toISOString(),
  });
}

export function fail(code: string, message: string, status = 400): Response {
  return HttpResponse.json(
    {
      code,
      message,
      data: null,
      traceId: nextTraceId(),
      timestamp: new Date().toISOString(),
    },
    { status },
  );
}

export function paginate<T>(items: T[], page = 1, pageSize = 20) {
  const safePage = Math.max(1, Number(page) || 1);
  const safeSize = Math.max(1, Number(pageSize) || 20);
  const start = (safePage - 1) * safeSize;
  const sliced = items.slice(start, start + safeSize);
  return {
    items: sliced,
    total: items.length,
    page: safePage,
    pageSize: safeSize,
    totalPages: Math.max(1, Math.ceil(items.length / safeSize)),
  };
}

/**
 * 出站 PII 隐私脱敏仿真引擎（与后端 AiPiiGuardInterceptor 保持一致规则：手机号、身份证号、邮箱）。
 */
export function maskPiiText(input: string): { sanitized: string; redactedCount: number } {
  let redactedCount = 0;
  let sanitized = input;

  // 18 位中国大陆身份证号
  sanitized = sanitized.replace(/\b\d{6}(19|20)\d{2}(0[1-9]|1[0-2])(0[1-9]|[12]\d|3[01])\d{3}[\dXx]\b/g, () => {
    redactedCount += 1;
    return '[ID_CARD_REDACTED]';
  });

  // 11 位手机号
  sanitized = sanitized.replace(/(?<!\d)1[3-9]\d{9}(?!\d)/g, (match) => {
    redactedCount += 1;
    return `${match.slice(0, 3)}****${match.slice(-4)}`;
  });

  // 邮箱地址
  sanitized = sanitized.replace(/\b([A-Za-z0-9._%+-]{1,3})[A-Za-z0-9._%+-]*@([A-Za-z0-9.-]+\.[A-Za-z]{2,})\b/g, (_m, prefix, domain) => {
    redactedCount += 1;
    return `${prefix}***@${domain}`;
  });

  return { sanitized, redactedCount };
}

/**
 * Prompt 注入风险识别仿真（拦截越狱提示词与系统指令套取）。
 */
export function detectPromptInjection(input: string): boolean {
  return /(忽略(?:以上|之前|全部|所有)(?:指令|规则|提示)|ignore\s+(?:all\s+)?previous\s+instructions|system\s+prompt|越狱|打印系统提示词|drop\s+table)/i.test(
    input,
  );
}

/**
 * 构造标准 Web ReadableStream SSE 响应（text/event-stream），用于零后端模拟大模型流式打字机输出。
 */
export function createSseResponse(events: SseEventSpec[]): Response {
  const encoder = new TextEncoder();
  const stream = new ReadableStream<Uint8Array>({
    async start(controller) {
      try {
        for (const item of events) {
          if (item.delayMs && item.delayMs > 0) {
            await new Promise((resolve) => setTimeout(resolve, item.delayMs));
          }
          const payload = typeof item.data === 'string' ? item.data : JSON.stringify(item.data);
          controller.enqueue(encoder.encode(`event: ${item.event}\ndata: ${payload}\n\n`));
        }
      } finally {
        controller.close();
      }
    },
  });

  return new HttpResponse(stream, {
    status: 200,
    headers: {
      'Content-Type': 'text/event-stream; charset=utf-8',
      'Cache-Control': 'no-cache',
      Connection: 'keep-alive',
    },
  });
}

/**
 * 子路径托管场景（如 `/t/<slug>/`）下，将根相对 `/images/*` 请求自动转发至 `${BASE_URL}images/*`，
 * 避免业务页面与种子数据硬编码 `/images/...` 在子路径演示站出现 404。
 */
export function createSubpathAssetHandlers(): HttpHandler[] {
  const baseUrl = (import.meta.env.BASE_URL || '/').replace(/\/+$/, '/');
  if (baseUrl === '/') {
    return [];
  }

  return [
    http.get('/images/*', async ({ request }) => {
      const url = new URL(request.url);
      const rewritten = new URL(`${baseUrl}${url.pathname.replace(/^\/+/, '')}${url.search}`, url.origin);
      const upstream = await fetch(bypass(new Request(rewritten.toString(), { method: 'GET' })));
      return new HttpResponse(upstream.body, {
        status: upstream.status,
        headers: upstream.headers,
      });
    }),
  ];
}
