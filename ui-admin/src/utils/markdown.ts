import { Marked, Renderer, type Tokens } from 'marked';

const HTML_ESCAPE_MAP: Record<string, string> = {
  '&': '&amp;',
  '<': '&lt;',
  '>': '&gt;',
  '"': '&quot;',
  "'": '&#39;',
};

function escapeHtml(raw: string): string {
  return raw.replace(/[&<>"']/g, (ch) => HTML_ESCAPE_MAP[ch] || ch);
}

/**
 * 校验 Markdown 链接/图片 URL 协议，阻断 `javascript:`、`data:`、`vbscript:` 等 XSS 载荷。
 */
function sanitizeUrl(raw?: string | null): string | null {
  if (!raw) {
    return null;
  }
  const trimmed = raw.trim();
  if (!trimmed) {
    return null;
  }
  // 严禁放行协议相对外链 `//evil.com` 及 WHATWG 反斜杠规范化路径 `/\evil.com`
  if (trimmed.startsWith('#')) {
    return trimmed;
  }
  if (trimmed.startsWith('/')) {
    if (trimmed.startsWith('//') || trimmed.includes('\\')) {
      return null;
    }
    try {
      const origin = typeof window !== 'undefined' ? window.location.origin : 'https://bootfather.local';
      const resolved = new URL(trimmed, origin);
      return resolved.origin === origin ? trimmed : null;
    } catch {
      return null;
    }
  }
  try {
    const parsed = new URL(trimmed);
    if (parsed.protocol === 'http:' || parsed.protocol === 'https:' || parsed.protocol === 'mailto:') {
      return parsed.href;
    }
    return null;
  } catch {
    return null;
  }
}

function createSafeMarkdownInstance(): Marked {
  const renderer = new Renderer();

  // 模型输出中的原始 HTML 片段统一转义为纯文本展示，防止存储型或流式注入型 XSS
  renderer.html = ({ text }: Tokens.HTML | Tokens.Tag): string => escapeHtml(text);

  renderer.code = ({ text, lang }: Tokens.Code): string => {
    const safeLang = (lang || '').trim().replace(/[^a-zA-Z0-9_#+-]/g, '');
    const langHeader = safeLang
      ? `<div class="bf-md-code-lang">${escapeHtml(safeLang)}</div>`
      : '';
    return `<div class="bf-md-code-block">${langHeader}<pre><code class="language-${escapeHtml(safeLang || 'text')}">${escapeHtml(text)}</code></pre></div>`;
  };

  renderer.codespan = ({ text }: Tokens.Codespan): string => {
    return `<code>${escapeHtml(text)}</code>`;
  };

  renderer.link = function (this: Renderer, { href, title, tokens }: Tokens.Link): string {
    const innerHtml = this.parser.parseInline(tokens);
    const safeHref = sanitizeUrl(href);
    if (!safeHref) {
      return innerHtml;
    }
    const titleAttr = title ? ` title="${escapeHtml(title)}"` : '';
    const externalAttrs = safeHref.startsWith('http')
      ? ' target="_blank" rel="noopener noreferrer"'
      : '';
    return `<a href="${escapeHtml(safeHref)}"${titleAttr}${externalAttrs}>${innerHtml}</a>`;
  };

  renderer.image = ({ href, title, text }: Tokens.Image): string => {
    const safeHref = sanitizeUrl(href);
    if (!safeHref || safeHref.startsWith('mailto:')) {
      return escapeHtml(text || '');
    }
    const titleAttr = title ? ` title="${escapeHtml(title)}"` : '';
    return `<img src="${escapeHtml(safeHref)}" alt="${escapeHtml(text || '')}"${titleAttr} loading="lazy" />`;
  };

  return new Marked({
    gfm: true,
    breaks: true,
    renderer,
  });
}

const safeMarked = createSafeMarkdownInstance();

/**
 * 将 AI 模型返回的 Markdown 文本安全渲染为 HTML（零原始 HTML 执行、协议白名单过滤）。
 */
export function renderSafeMarkdown(source?: string | null): string {
  if (!source) {
    return '';
  }
  return safeMarked.parse(source, { async: false }) as string;
}
