/**
 * Generates, from seed/catalogue.ts:
 *   backend/src/main/resources/seed/catalogue.json   development seed data (loaded by CatalogueSeeder)
 *   docs/IMAGE_MANIFEST.csv                           one row per image file
 *   docs/IMAGE_PROMPTS.md                             one ready-to-use prompt per file
 * Run: node seed/build.ts   (Node 22.18+ runs TypeScript directly)
 */
import { existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { BRANDS, CATEGORIES, CATEGORY_NAMES, PRODUCTS, type Kind, type Product, type SizeRun } from './catalogue.ts';

const root = join(dirname(fileURLToPath(import.meta.url)), '..');

const slugify = (s: string) =>
  s.toLowerCase().normalize('NFKD').replace(/[̀-ͯ]/g, '').replace(/&/g, 'and').replace(/["'’]/g, '')
    .replace(/[^a-z0-9]+/g, '-').replace(/^-|-$/g, '');

const titleCase = (slug: string) => CATEGORY_NAMES[slug] ?? slug.split('-').map((w) => w[0]!.toUpperCase() + w.slice(1)).join(' ');

// ---- sizes -------------------------------------------------------------------------------------
const range = (from: number, to: number, step = 0.5) => {
  const out: number[] = [];
  for (let v = from; v <= to + 1e-9; v += step) out.push(Math.round(v * 10) / 10);
  return out;
};
const SIZE_RUNS: Record<SizeRun, { system: string; labels: string[] }> = {
  MEN_US: { system: 'US_M', labels: range(7, 13).map(String) },
  WOMEN_US: { system: 'US_W', labels: range(5, 11).map(String) },
  BIG_KIDS: { system: 'US_Y', labels: range(3.5, 7).map((v) => `${v}Y`) },
  LITTLE_KIDS: { system: 'US_C', labels: [...range(10.5, 13.5).map((v) => `${v}C`), ...range(1, 3).map((v) => `${v}Y`)] },
  TODDLER: { system: 'US_C', labels: range(2, 10, 1).map((v) => `${v}C`) },
  CLOTHING: { system: 'CLOTHING', labels: ['XS', 'S', 'M', 'L', 'XL', 'XXL'] },
  KIDS_CLOTHING: { system: 'CLOTHING_YOUTH', labels: ['YS', 'YM', 'YL', 'YXL'] },
  SOCKS: { system: 'SOCK', labels: ['S', 'M', 'L'] },
  ONE_SIZE: { system: 'ONE_SIZE', labels: ['One size'] },
};

// Deterministic pseudo-random so the seed is stable between runs.
function hash(s: string) {
  let h = 2166136261;
  for (const c of s) h = Math.imul(h ^ c.charCodeAt(0), 16777619);
  return h >>> 0;
}

/** Stock per SKU: mostly healthy, some low (1–3), some sold out. */
function stockFor(sku: string, index: number, count: number): number {
  const h = hash(sku) % 100;
  const edge = index === 0 || index === count - 1;
  if (h < 9) return 0; // sold out
  if (h < 18 || edge) return 1 + (h % 3); // low stock
  return 4 + (h % 18);
}

// ---- images --------------------------------------------------------------------------------------
type View = 'main' | 'front' | 'back' | 'top' | 'lifestyle';
const VIEW_TYPE: Record<View, string> = { main: 'MAIN', front: 'FRONT', back: 'BACK', top: 'TOP', lifestyle: 'LIFESTYLE' };

function viewsFor(p: Product): View[] {
  if (!p.feature) return ['main'];
  if (p.kind === 'apparel') return ['main', 'back', 'lifestyle'];
  if (p.kind === 'accessory') return ['main', 'lifestyle'];
  return ['main', 'front', 'back', 'top', 'lifestyle'];
}

const STUDIO = 'soft diffused studio lighting, subtle soft contact shadow, seamless plain pale warm grey background (#F4F4F1), photorealistic product photography, sharp focus, 1:1 square, 2000x2000 px';
const NO_BRANDS = 'Original design: no logos, no brand marks, no text, no recognisable existing shoe design.';

function framing(kind: Kind, view: View, audience: string): string {
  const footwear = kind === 'shoe' || kind === 'boot' || kind === 'sandal';
  if (view === 'lifestyle') {
    return footwear
      ? `Lifestyle photo: worn on the feet of ${audience} walking on a city sidewalk, cropped mid-calf, natural daylight, shallow depth of field, the shoe clearly visible`
      : `Lifestyle photo: worn or carried by ${audience} on a city street, natural daylight, shallow depth of field, product clearly visible, face not shown`;
  }
  if (footwear) {
    return {
      main: 'Single shoe, side profile (lateral side) facing left, centred low in the frame with generous space around it',
      front: 'Single shoe, three-quarter front view from slightly above, toe toward camera, centred',
      back: 'Single shoe, straight-on heel view, centred',
      top: 'Pair of shoes seen directly from above, side by side, centred',
    }[view];
  }
  if (kind === 'apparel') {
    return view === 'back' ? 'Ghost-mannequin product photo, back view, centred' : 'Ghost-mannequin product photo, front view, centred';
  }
  return 'Product photo, three-quarter view, centred with generous space around it';
}

const AUDIENCE: Record<string, string> = { MEN: 'an adult man', WOMEN: 'an adult woman', UNISEX: 'a young adult', KIDS: 'a child' };

/** One filterable material per product, from the upper description. */
function materialOf(p: Product): string | null {
  const u = (p.upper ?? '').toLowerCase();
  const order: Array<[string, string]> = [['suede', 'Suede'], ['nubuck', 'Nubuck'], ['leather', 'Leather'], ['canvas', 'Canvas'], ['knit', 'Knit'],
    ['mesh', 'Mesh'], ['ripstop', 'Textile'], ['textile', 'Textile'], ['woven', 'Textile'], ['fleece', 'Fleece'], ['cotton', 'Cotton'],
    ['rubber', 'Rubber'], ['foam', 'Foam'], ['nylon', 'Nylon'], ['polyester', 'Polyester'], ['synthetic', 'Synthetic']];
  return order.find(([k]) => u.includes(k))?.[1] ?? null;
}

// ---- build ----------------------------------------------------------------------------------------
const nameCounts = new Map<string, number>();
PRODUCTS.forEach((p) => nameCounts.set(p.name, (nameCounts.get(p.name) ?? 0) + 1));
const GENDER_SUFFIX: Record<string, string> = { MEN: 'mens', WOMEN: 'womens', UNISEX: 'unisex', KIDS: 'kids' };
const AGE_SUFFIX: Record<string, string> = { BIG_KIDS: 'big-kids', LITTLE_KIDS: 'little-kids', INFANT_TODDLER: 'toddler' };

const brandCode = (brand: string) => brand.replace(/[^A-Za-z]/g, '').slice(0, 3).toUpperCase();

const manifest: string[][] = [['product', 'colour', 'style_code', 'view', 'image_type', 'file_name', 'priority', 'source', 'licence', 'illustrative']];
const prompts: string[] = [];
const seedProducts: unknown[] = [];

PRODUCTS.forEach((p, pi) => {
  const base = slugify(p.name);
  const slug = (nameCounts.get(p.name) ?? 0) > 1 ? `${base}-${p.ageGroup ? AGE_SUFFIX[p.ageGroup] : GENDER_SUFFIX[p.gender]}` : base;
  const run = SIZE_RUNS[p.sizes];
  const widths = p.widths ?? ['STANDARD'];
  const views = viewsFor(p);
  const audience = AUDIENCE[p.gender]!;

  prompts.push(`\n## ${p.brand} ${p.name} (${slug})\n`);

  const colourways = p.colourways.map((c, ci) => {
    const styleCode = `${brandCode(p.brand)}-${String(1001 + pi)}-${String((ci + 1) * 100).padStart(3, '0')}`;
    const colourSlug = slugify(c.name);
    const images = views.map((view, vi) => {
      const file = `${slug}--${colourSlug}--${view}.png`;
      const primary = view === 'main';
      const alt =
        view === 'lifestyle'
          ? `${p.brand} ${p.name} in ${c.name}, worn outdoors`
          : `${p.brand} ${p.name} in ${c.name}, ${view === 'main' ? (p.kind === 'apparel' ? 'front' : 'side') : view} view`;
      manifest.push([`${p.brand} ${p.name}`, c.name, styleCode, view, VIEW_TYPE[view], `seed-images/products/${file}`,
        primary ? '1 (required to publish)' : '2 (gallery)', 'AI-generated (owner)', 'Original AI image owned by Block & Sole', 'true']);
      prompts.push(
        `**\`${file}\`** ${primary ? '(required)' : '(gallery)'}\n\n` +
        `> ${framing(p.kind, view, audience)}. Subject: an original, unbranded ${p.shape}, ${c.look}. ${view === 'lifestyle' ? 'Natural colours.' : STUDIO[0]!.toUpperCase() + STUDIO.slice(1) + '.'} ${NO_BRANDS}\n`,
      );
      return { file, view, type: VIEW_TYPE[view], primary, position: vi, alt };
    });

    const variants = widths.flatMap((width, wi) =>
      run.labels.map((label, li) => {
        const sku = `${styleCode}-${label.replace(/[^A-Za-z0-9.]/g, '').replace('.', '_')}${width === 'WIDE' ? '-W' : ''}`;
        return {
          sku,
          size: label,
          sizeSystem: run.system,
          sizeSort: li + 1,
          width,
          barcode: `0${String(hash(sku)).padStart(10, '0').slice(0, 10)}${wi}`,
          weightGrams: p.kind === 'boot' ? 900 : p.kind === 'accessory' || p.kind === 'apparel' ? 300 : 700,
          stock: stockFor(sku, li, run.labels.length),
        };
      }),
    );

    return {
      styleCode, name: c.name, filterColour: c.filter, regularPrice: c.price.toFixed(2),
      salePrice: c.sale?.toFixed(2) ?? null, costPrice: c.cost.toFixed(2), position: ci, images, variants,
    };
  });

  seedProducts.push({
    slug, name: p.name, brand: p.brand, gender: p.gender, ageGroup: p.ageGroup ?? null, categories: p.categories,
    description: p.description, upperMaterial: p.upper ?? null, material: materialOf(p), soleMaterial: p.sole ?? null, closure: p.closure ?? null,
    cushioning: p.cushioning ?? null, activity: p.activity ?? null, waterproof: p.waterproof ?? false, fitNote: p.fit ?? null,
    tags: p.tags, taxCategory: p.tax, releaseInDays: p.releaseInDays ?? -(10 + (pi * 7) % 120), feature: p.feature ?? false, colourways,
  });
});

const categories = Object.entries(CATEGORIES).flatMap(([dept, children], di) => [
  { path: dept, slug: dept, name: titleCase(dept), parent: null, position: di },
  ...children.map((child, ci) => ({ path: `${dept}/${child}`, slug: child, name: titleCase(child), parent: dept, position: ci })),
]);

const seed = {
  generatedFrom: 'seed/catalogue.ts (run node seed/build.ts)',
  brands: BRANDS.map((b) => ({ ...b, slug: slugify(b.name) })),
  categories,
  products: seedProducts,
};

const out = (path: string, content: string) => {
  mkdirSync(dirname(join(root, path)), { recursive: true });
  writeFileSync(join(root, path), content);
  console.warn(`wrote ${path}`);
};

out('backend/src/main/resources/seed/catalogue.json', JSON.stringify(seed, null, 1) + '\n');

const csv = (cells: string[]) => cells.map((c) => (/[",\n]/.test(c) ? `"${c.replace(/"/g, '""')}"` : c)).join(',');
// Campaign photos: one row per entry in seed-images/campaign/credits.json (Unsplash, not AI).
const creditsFile = join(root, 'seed-images/campaign/credits.json');
const campaign: Array<{ file: string; source: string; licence: string; credit: string }> = existsSync(creditsFile)
  ? JSON.parse(readFileSync(creditsFile, 'utf8'))
  : [];
for (const c of campaign) {
  manifest.push(['Campaign', '', '', 'lifestyle', 'CAMPAIGN', `seed-images/campaign/${c.file}`, 'campaign', `${c.credit} (${c.source})`, c.licence, 'false']);
}

out('docs/IMAGE_MANIFEST.csv', manifest.map(csv).join('\n') + '\n');

const required = manifest.filter((r) => r[6]?.startsWith('1')).length;
const gallery = manifest.length - 1 - required - campaign.length;
out(
  'docs/IMAGE_PROMPTS.md',
  `# Image prompts

Generated by \`node seed/build.ts\` from \`seed/catalogue.ts\`. **${required} required images** (one per colour, needed to publish) and **${gallery} gallery images** for feature products.

All products and brands are invented. These are original AI images for **illustrative demo products only** (spec section 7). The product page shows "Illustrative image".

## How to deliver
1. Generate each image with the prompt under its file name. Any capable image model works. Keep one model and style for the whole set.
2. Export **PNG or JPG, at least 1000 px on the short side** (2000 x 2000 recommended), under 10 MB.
3. Save with the **exact file name** into \`seed-images/products/\`.
4. Check every image: no logos, no text, no famous shoe it imitates, shoe matches the colour description. Reject and regenerate if not.
5. Restart the backend with the \`dev\` profile. The seeder uploads new files and publishes every product whose colours all have a main image.

Start with the required (main) images; the shop fills in as they arrive.

## Shared style (already included in each prompt)
- Studio shots: ${STUDIO}.
- ${NO_BRANDS}
` + prompts.join('\n'),
);
console.warn(`${PRODUCTS.length} products, ${required} required images, ${gallery} gallery images`);
