import { readFile } from 'node:fs/promises';
import { resolve } from 'node:path';
import type { Plugin } from 'vite';
import { SECURITY_HEADERS } from './security-headers.ts';

/**
 * Does locally what nginx's server-side include does in production (D115): fills index.html's head with the
 * address's tags from the API, and its <html lang>. Dev and `vite preview` therefore show crawlers' view too.
 * If the API does not answer within 1.5 s the default title stays, as in production.
 */
const BLOCK = /<!--# block name="seo_default" -->([\s\S]*?)<!--# endblock -->\s*<!--# include virtual="[^"]*" stub="seo_default" -->/;
const LANG = /<!--# echo var='page_lang' default='en-CA' -->/;

export async function fillHead(html: string, url: string, apiTarget: string): Promise<string> {
  const path = new URL(url, 'http://local').pathname;
  const withLang = html.replace(LANG, /^\/fr(\/|$)/.test(path) ? 'fr-CA' : 'en-CA');
  const match = BLOCK.exec(withLang);
  if (!match) return withLang;
  let tags = match[1] ?? '';
  try {
    const res = await fetch(`${apiTarget}/api/v1/seo/head?path=${encodeURIComponent(path)}`, {
      signal: AbortSignal.timeout(1500),
    });
    if (res.ok) tags = await res.text();
  } catch {
    // API not running: keep the default title.
  }
  return withLang.slice(0, match.index) + tags + withLang.slice(match.index + match[0].length);
}

/** Page addresses, not files, API calls or Vite's own requests. */
function isPage(url: string, accept: string | undefined): boolean {
  const path = url.split('?')[0] ?? '';
  return (accept ?? '').includes('text/html') && !/\.[a-z0-9]+$/i.test(path)
    && !/^\/(api|media|assets|@|__|node_modules|src)/.test(path);
}

export function seoHead(apiTarget: string): Plugin {
  return {
    name: 'block-and-sole-seo-head',
    transformIndexHtml: {
      order: 'post',
      handler: (html, ctx) => (ctx.server ? fillHead(html, ctx.originalUrl ?? ctx.path, apiTarget) : html),
    },
    configurePreviewServer(server) {
      const shell = resolve(server.config.root, server.config.build.outDir, 'index.html');
      server.middlewares.use((req, res, next) => {
        if (req.method !== 'GET' || !req.url || !isPage(req.url, req.headers.accept)) return next();
        readFile(shell, 'utf8')
          .then((html) => fillHead(html, req.url ?? '/', apiTarget))
          .then((html) => {
            for (const [name, value] of Object.entries(SECURITY_HEADERS)) res.setHeader(name, value);
            res.setHeader('Content-Type', 'text/html; charset=utf-8');
            res.setHeader('Cache-Control', 'no-cache');
            res.end(html);
          })
          .catch(next);
      });
    },
  };
}
