import AxeBuilder from '@axe-core/playwright';
import { expect, type Page } from '@playwright/test';
import { execFileSync } from 'node:child_process';
import { createHmac } from 'node:crypto';

/** Shared by the account specs. Emails are read from Mailpit (MAILPIT_URL, default http://localhost:8025). */
export const SHOTS = '../docs/screenshots';
const MAILPIT = process.env.MAILPIT_URL ?? 'http://localhost:8025';
export const PASSWORD = 'Quiet-river-stone-42';
const WIDTHS = [
  { label: '1440', width: 1440, height: 900 },
  { label: '360', width: 360, height: 780 },
];

export async function settle(page: Page) {
  await page.waitForLoadState('networkidle');
  await expect(page.locator('[aria-busy="true"]')).toHaveCount(0);
  await page.evaluate(() => document.fonts.ready);
}

export async function expectAccessible(page: Page) {
  const results = await new AxeBuilder({ page }).withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22aa']).analyze();
  const summary = results.violations.map((v) => `${v.id} (${v.impact}): ${v.nodes.map((n) => n.target.join(' ')).join(', ')}`);
  expect(summary).toEqual([]);
}

export async function shoot(page: Page, name: string) {
  for (const { label, width, height } of WIDTHS) {
    await page.setViewportSize({ width, height });
    await settle(page);
    await page.screenshot({ path: `${SHOTS}/${name}-${label}.png`, fullPage: true });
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
    "redis-cli --scan --pattern 'bs:rl:*' | xargs -r redis-cli del"], { cwd: '..', stdio: 'pipe' });
}
