import { mkdtempSync, readdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { brotliDecompressSync } from 'node:zlib';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { precompress } from '../scripts/precompress.ts';

describe('precompress', () => {
  let folder: string;
  beforeEach(() => { folder = mkdtempSync(join(tmpdir(), 'precompress-')); });
  afterEach(() => { rmSync(folder, { recursive: true }); });

  it('writes a Brotli copy of every script and style, and of nothing else', async () => {
    const script = 'export const shoe = "é";\n'.repeat(200);
    writeFileSync(join(folder, 'a.js'), script);
    writeFileSync(join(folder, 'tiny.js'), '1');
    writeFileSync(join(folder, 'b.css'), 'a{color:red}');
    writeFileSync(join(folder, 'font.woff2'), 'x');

    expect(await precompress(folder)).toBe(3);
    expect(readdirSync(folder).sort()).toEqual(['a.js', 'a.js.br', 'b.css', 'b.css.br', 'font.woff2', 'tiny.js', 'tiny.js.br']);
    const small = readFileSync(join(folder, 'a.js.br'));
    expect(small.length).toBeLessThan(script.length / 10);
    expect(brotliDecompressSync(small).toString('utf8')).toBe(script);
  });
});
