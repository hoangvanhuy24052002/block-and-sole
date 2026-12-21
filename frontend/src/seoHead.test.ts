import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { fillHead } from '../seo-head.ts';

/** The local stand-in for nginx's server-side include (D115) must read the same page shell nginx does. */
describe('page tags in the shell', () => {
  const shell = readFileSync(resolve(process.cwd(), 'index.html'), 'utf8');
  afterEach(() => vi.unstubAllGlobals());

  it('puts the API answer in place of the default and sets the language from the address', async () => {
    const fetch = vi.fn().mockResolvedValue(new Response('<title>Soldes | Block &amp; Sole</title>', { status: 200 }));
    vi.stubGlobal('fetch', fetch);
    const html = await fillHead(shell, '/fr/sale?page=2', 'http://api');
    expect(fetch).toHaveBeenCalledWith('http://api/api/v1/seo/head?path=%2Ffr%2Fsale', expect.anything());
    expect(html).toContain('<html lang="fr-CA">');
    expect(html).toContain('<title>Soldes | Block &amp; Sole</title>');
    expect(html).not.toContain('<!--#');
    expect(html.match(/<title>/g)).toHaveLength(1);
  });

  it('keeps the default title when the API does not answer', async () => {
    vi.stubGlobal('fetch', vi.fn().mockRejectedValue(new Error('down')));
    const html = await fillHead(shell, '/men', 'http://api');
    expect(html).toContain('<html lang="en-CA">');
    expect(html).toContain('<title>Block &amp; Sole</title>');
    expect(html).not.toContain('<!--#');
  });
});
