/**
 * Writes the static logo files (light and dark wordmark and mark, plus favicon) from the shared geometry.
 * Run with: npm run brand   (Node 22.18+ runs TypeScript directly)
 */
import { mkdirSync, writeFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { BRAND_COLOURS, MARK, WORDMARK, toSvg } from '../src/components/brand/geometry.ts';

const root = join(dirname(fileURLToPath(import.meta.url)), '..', 'public');
const brand = join(root, 'brand');
mkdirSync(brand, { recursive: true });

const mark = { cells: MARK.cells, width: MARK.size, height: MARK.size };
const files: Record<string, string> = {
  [join(brand, 'wordmark-dark.svg')]: toSvg(WORDMARK, 'dark', 'Block & Sole'),
  [join(brand, 'wordmark-light.svg')]: toSvg(WORDMARK, 'light', 'Block & Sole'),
  [join(brand, 'mark-dark.svg')]: toSvg(mark, 'dark', 'Block & Sole'),
  [join(brand, 'mark-light.svg')]: toSvg(mark, 'light', 'Block & Sole'),
  [join(root, 'favicon.svg')]: toSvg(mark, 'light', 'Block & Sole', BRAND_COLOURS.charcoal),
};

for (const [path, svg] of Object.entries(files)) {
  writeFileSync(path, svg);
  console.warn(`wrote ${path}`);
}
