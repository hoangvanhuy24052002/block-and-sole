import AxeBuilder from '@axe-core/playwright';
import { expect, type Page } from '@playwright/test';
import { execFileSync } from 'node:child_process';
import { createHmac } from 'node:crypto';
import zlib from 'node:zlib';

/** Shared by the account specs. Emails are read from Mailpit (MAILPIT_URL, default http://localhost:8025). */
export const SHOTS = '../docs/screenshots';
const MAILPIT = process.env.MAILPIT_URL ?? 'http://localhost:8025';
/** The Redis database of the shop under test: two copies of the shop can be tested side by side. */
const REDIS_DB = Number(process.env.REDIS_DB ?? 0);
export const PASSWORD = 'Quiet-river-stone-42';
const WIDTHS = [
  { label: '1440', width: 1440, height: 900 },
  { label: '360', width: 360, height: 780 },
];

export async function settle(page: Page) {
  // Capped: a request to Stripe's own site that never answers would otherwise hold the test until it times out.
  // A request of ours that hangs still fails below, because its part of the page stays busy.
  await page.waitForLoadState('networkidle', { timeout: 8000 }).catch(() => undefined);
  await expect(page.locator('[aria-busy="true"]')).toHaveCount(0);
  await page.evaluate(() => document.fonts.ready);
  // Let transitions started by a resize finish (the header's height takes 200 ms, and until then the logo is still
  // desktop-sized, so a phone screenshot came out 10-90 px wider than 360). Endless animations are skipped.
  await page.evaluate(() => Promise.all(document.getAnimations()
    .filter((a) => Number.isFinite(a.effect?.getComputedTiming().endTime ?? Infinity))
    .map((a) => a.finished.catch(() => undefined))));
}

export async function expectAccessible(page: Page) {
  // Colour checks during a fade-in see half-transparent text: let finite animations finish first.
  // Capped at 2 s: an animation on an element that is not painted may never report that it finished.
  await page.evaluate(() => Promise.race([
    Promise.all(document.getAnimations()
      .filter((a) => a.effect?.getTiming().iterations !== Infinity)
      .map((a) => a.finished.catch(() => undefined))),
    new Promise((resolve) => setTimeout(resolve, 2000)),
  ]));
  const results = await new AxeBuilder({ page }).withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22aa']).analyze();
  const summary = results.violations.map((v) => `${v.id} (${v.impact}): ${v.nodes.map((n) => `${n.target.join(' ')} ${n.html.slice(0, 160)}`).join(', ')}`);
  expect(summary).toEqual([]);
}

/** Heading words cut in two at the end of a line ("WHAT'" and "S"). A break after a hyphen, or in an email address, is fine. */
export function brokenWords(page: Page) {
  return page.evaluate(() => [...document.querySelectorAll('h1, h2, h3, h4')].flatMap((heading) => {
    const words: string[] = [];
    const walker = document.createTreeWalker(heading, NodeFilter.SHOW_TEXT);
    while (walker.nextNode()) {
      const node = walker.currentNode;
      for (const match of (node.textContent ?? '').matchAll(/[^\s-]+/g)) {
        const range = document.createRange();
        range.setStart(node, match.index);
        range.setEnd(node, match.index + match[0].length);
        if (new Set([...range.getClientRects()].map((rect) => Math.round(rect.top))).size > 1 && !match[0].includes('@')) words.push(match[0]);
      }
    }
    return words;
  }));
}

export async function shoot(page: Page, name: string) {
  for (const { label, width, height } of WIDTHS) {
    await page.setViewportSize({ width, height });
    await settle(page);
    // From the top: wherever a page is scrolled to, the sticky header covers part of something you could tap.
    await page.evaluate(() => window.scrollTo({ top: 0, behavior: 'instant' }));
    await page.screenshot({ path: `${SHOTS}/${name}-${label}.png`, fullPage: true });
    expect(await brokenWords(page), `split words in headings at ${label} px`).toEqual([]);
    await expectAccessible(page);
  }
  await page.setViewportSize({ width: 1440, height: 900 });
}

/** Waits for an email to `to` whose subject contains `subject` and returns the link with a token. */
export async function linkFromEmail(page: Page, to: string, subject: string): Promise<string> {
  let link: string | undefined;
  await expect
    .poll(
      async () => {
        const search = await page.request.get(`${MAILPIT}/api/v1/search`, { params: { query: `to:"${to}" subject:"${subject}"` } });
        const found = (await search.json()) as { messages: Array<{ ID: string }> };
        const id = found.messages[0]?.ID;
        if (!id) return false;
        const message = (await (await page.request.get(`${MAILPIT}/api/v1/message/${id}`)).json()) as { Text: string };
        link = /https?:\/\/\S+#token=[A-Za-z0-9_-]+/.exec(message.Text)?.[0];
        return Boolean(link);
      },
      { timeout: 30_000, intervals: [1000] },
    )
    .toBe(true);
  // Emails link to APP_PUBLIC_URL; open the same path on the site under test.
  if (!link) throw new Error(`No email with a link reached ${to}`);
  const url = new URL(link);
  return url.pathname + url.hash;
}

/** Runs SQL in the local compose database: test set-up only (for example granting a staff role). */
export function sql(statement: string) {
  execFileSync('docker', ['compose', 'exec', '-T', 'postgres', 'psql', '-U', process.env.DB_USERNAME ?? 'blockandsole',
    '-d', process.env.DB_NAME ?? 'blockandsole', '-v', 'ON_ERROR_STOP=1', '-c', statement], { cwd: '..', stdio: 'pipe' });
}

/** Runs a query and returns its rows, one per line, columns joined by |. */
export function sqlRows(query: string): string[] {
  const out = execFileSync('docker', ['compose', 'exec', '-T', 'postgres', 'psql', '-U', process.env.DB_USERNAME ?? 'blockandsole',
    '-d', process.env.DB_NAME ?? 'blockandsole', '-At', '-v', 'ON_ERROR_STOP=1', '-c', query], { cwd: '..', stdio: 'pipe' });
  return out.toString('utf8').split(/\r?\n/).filter((line) => line !== '');
}

/** The authenticator-app code for a base32 key (RFC 6238: SHA-1, 30 s, 6 digits), `offset` steps from now. */
export function totp(key: string, offset = 0): string {
  const alphabet = 'ABCDEFGHIJKLMNOPQRSTUVWXYZ234567';
  const bytes: number[] = [];
  let buffer = 0;
  let bits = 0;
  for (const c of key.replace(/\s/g, '')) {
    buffer = ((buffer << 5) | alphabet.indexOf(c)) & 0xfff;
    bits += 5;
    if (bits >= 8) {
      bytes.push((buffer >>> (bits - 8)) & 0xff);
      bits -= 8;
    }
  }
  const counter = Buffer.alloc(8);
  counter.writeBigUInt64BE(BigInt(Math.floor(Date.now() / 30_000) + offset));
  const hash = createHmac('sha1', Buffer.from(bytes)).update(counter).digest();
  const at = hash.readUInt8(hash.length - 1) & 0x0f;
  const value = hash.readUInt32BE(at) & 0x7fffffff;
  return String(value % 1_000_000).padStart(6, '0');
}

/**
 * Clears the local rate-limit counters (keys bs:rl:*) in the compose Redis. Every e2e account signs up
 * from 127.0.0.1, so the real limit of 10 registrations per hour would otherwise stop repeated runs.
 */
export function resetRateLimits() {
  execFileSync('docker', ['compose', 'exec', '-T', 'redis', 'sh', '-c',
    `redis-cli -n ${REDIS_DB} --scan --pattern 'bs:rl:*' | xargs -r redis-cli -n ${REDIS_DB} del`], { cwd: '..', stdio: 'pipe' });
}

/** Deletes the catalogue caches (keys bs:cache:*) in the compose Redis after test-only catalogue changes. */
export function clearCatalogueCache() {
  execFileSync('docker', ['compose', 'exec', '-T', 'redis', 'sh', '-c',
    `redis-cli -n ${REDIS_DB} --scan --pattern 'bs:cache:*' | xargs -r redis-cli -n ${REDIS_DB} del`], { cwd: '..', stdio: 'pipe' });
}

export const TEST_PRODUCT = '/products/e2e-bag-runner';

/**
 * Puts one test product on sale for the bag checks: two colours (one on sale), sizes 9–11, with size 9
 * of the white colour sold out and only 2 of size 10 left. Its picture is the site's own logo mark (stored
 * as a non-local file so its saved address is used as is), so nothing is downloaded. Idempotent; {@link retireTestProduct} archives it again afterwards.
 */
export function liveTestProduct() {
  sql(`
    INSERT INTO brand (slug, name) VALUES ('e2e-testline', 'Testline') ON CONFLICT (slug) DO NOTHING;
    INSERT INTO product (slug, name, brand_id, gender, description, tax_category, release_at, material, status, published_at)
    VALUES ('e2e-bag-runner', 'Bag Test Runner', (SELECT id FROM brand WHERE slug = 'e2e-testline'), 'MEN',
            'Test product for automated browser checks.', 'FOOTWEAR_ADULT', now() - INTERVAL '5 days', 'Mesh', 'ACTIVE', now())
    ON CONFLICT (slug) DO UPDATE SET status = 'ACTIVE', updated_at = now();
    INSERT INTO product_category (product_id, category_id)
    SELECT p.id, c.id FROM product p, category c WHERE p.slug = 'e2e-bag-runner' AND c.path = 'men' ON CONFLICT DO NOTHING;
    INSERT INTO colourway (product_id, style_code, name, filter_colour, regular_price, sale_price, position)
    SELECT p.id, v.code, v.name, v.colour, 140.00, v.sale, v.pos FROM product p,
      (VALUES ('E2E-BAG-WHT', 'Cloud White', 'white', NULL::NUMERIC, 0), ('E2E-BAG-BLK', 'Night Black', 'black', 105.00, 1))
        AS v(code, name, colour, sale, pos)
    WHERE p.slug = 'e2e-bag-runner' ON CONFLICT (style_code) DO NOTHING;
    INSERT INTO product_variant (colourway_id, sku, size_label, size_system, size_sort)
    SELECT c.id, c.style_code || '-' || s.size, s.size, 'US_M', s.sort FROM colourway c,
      (VALUES ('9', 1), ('10', 2), ('11', 3)) AS s(size, sort)
    WHERE c.style_code IN ('E2E-BAG-WHT', 'E2E-BAG-BLK') ON CONFLICT (sku) DO NOTHING;
    WITH added AS (
      INSERT INTO inventory (variant_id, location_id, on_hand)
      SELECT v.id, (SELECT id FROM location WHERE code = 'WH-ON-01'),
             CASE v.sku WHEN 'E2E-BAG-WHT-9' THEN 0 WHEN 'E2E-BAG-WHT-10' THEN 2 ELSE 20 END
      FROM product_variant v WHERE v.sku LIKE 'E2E-BAG-%'
      ON CONFLICT (variant_id, location_id) DO NOTHING RETURNING variant_id, location_id, on_hand)
    INSERT INTO stock_movement (variant_id, location_id, on_hand_change, reason, reference)
    SELECT variant_id, location_id, on_hand, 'ADJUSTMENT', 'e2e' FROM added WHERE on_hand > 0;
    INSERT INTO product_image (colourway_id, storage_provider, storage_key, url, image_type, alt_text, is_primary,
                               width, height, file_size, format, status, created_by, illustrative)
    SELECT c.id, 'CLOUDINARY', 'e2e/' || c.style_code, '/brand/mark-dark.svg', 'MAIN', 'Test product placeholder', TRUE,
           1200, 1200, 1, 'png', 'READY', 'e2e', TRUE
    FROM colourway c WHERE c.style_code IN ('E2E-BAG-WHT', 'E2E-BAG-BLK')
    ON CONFLICT (storage_provider, storage_key) DO NOTHING;`);
  clearCatalogueCache();
}

/** Takes the test product off sale again, so the dev storefront shows only real products. */
export function retireTestProduct() {
  sql("UPDATE product SET status = 'ARCHIVED', updated_at = now() WHERE slug = 'e2e-bag-runner'");
  clearCatalogueCache();
}

/** A solid-colour PNG made in memory, so the image checks need no downloaded or committed photo. */
export function solidPng(width: number, height: number, rgb: [number, number, number]): Buffer {
  const row = Buffer.alloc(1 + width * 3);
  for (let x = 0; x < width; x += 1) row.set(rgb, 1 + x * 3);
  const raw = Buffer.concat(Array.from({ length: height }, () => row));
  const chunk = (type: string, data: Buffer) => {
    const body = Buffer.concat([Buffer.from(type, 'ascii'), data]);
    const length = Buffer.alloc(4);
    length.writeUInt32BE(data.length);
    const crc = Buffer.alloc(4);
    crc.writeUInt32BE(zlib.crc32(body));
    return Buffer.concat([length, body, crc]);
  };
  const header = Buffer.alloc(13);
  header.writeUInt32BE(width, 0);
  header.writeUInt32BE(height, 4);
  header.set([8, 2, 0, 0, 0], 8); // 8-bit RGB
  return Buffer.concat([Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]), chunk('IHDR', header),
    chunk('IDAT', zlib.deflateSync(raw)), chunk('IEND', Buffer.alloc(0))]);
}

/** The value of an admin date and time field `minutes` from now: these fields are in the store's time (Toronto), whatever this computer's. */
export function storeTime(minutes: number, onTheHour = false) {
  const text = new Date(Date.now() + minutes * 60_000).toLocaleString('sv-SE', { timeZone: 'America/Toronto' }).replace(' ', 'T').slice(0, 16);
  return onTheHour ? `${text.slice(0, 13)}:00` : text;
}
