import { writeFileSync } from 'node:fs';
import { expect, test, type Page } from '@playwright/test';
import { TEST_PRODUCT, liveTestProduct, retireTestProduct } from './helpers';

/**
 * Page speed on a mid-range phone (D122): LCP, INP and CLS with a phone screen, a 4× slower CPU and a slow 4G
 * network (150 ms round trip, 1.6 Mbit/s down, 750 kbit/s up). Run against the production build
 * (`vite preview`), not the dev server: `npm run speed` (left out of `npm run e2e`). Each page loads three times; the median is reported.
 * Targets from the spec: LCP under 2.5 s, INP under 200 ms, CLS under 0.1.
 */
test.use({ viewport: { width: 412, height: 915 }, deviceScaleFactor: 2.6, isMobile: true, hasTouch: true });
test.setTimeout(600_000);

type Vitals = { lcp: number; cls: number; inp: number };

const OBSERVE = () => {
  const w = window as unknown as { __vitals: { lcp: number; cls: number; inp: number } };
  w.__vitals = { lcp: 0, cls: 0, inp: 0 };
  new PerformanceObserver((list) => {
    for (const e of list.getEntries()) w.__vitals.lcp = e.startTime;
  }).observe({ type: 'largest-contentful-paint', buffered: true });
  new PerformanceObserver((list) => {
    for (const e of list.getEntries() as (PerformanceEntry & { value: number; hadRecentInput: boolean })[]) {
      if (!e.hadRecentInput) w.__vitals.cls += e.value;
    }
  }).observe({ type: 'layout-shift', buffered: true });
  new PerformanceObserver((list) => {
    for (const e of list.getEntries() as (PerformanceEntry & { interactionId?: number })[]) {
      if (e.interactionId) w.__vitals.inp = Math.max(w.__vitals.inp, e.duration);
    }
  }).observe({ type: 'event', buffered: true, durationThreshold: 16 } as PerformanceObserverInit);
};

async function throttle(page: Page) {
  const cdp = await page.context().newCDPSession(page);
  await cdp.send('Network.enable');
  await cdp.send('Network.emulateNetworkConditions', {
    offline: false, latency: 150, downloadThroughput: (1.6 * 1024 * 1024) / 8, uploadThroughput: (750 * 1024) / 8,
  });
  await cdp.send('Emulation.setCPUThrottlingRate', { rate: 4 });
}

/** A typical first tap on each page, for INP. */
const INTERACTIONS: Record<string, (page: Page) => Promise<void>> = {
  home: (page) => page.getByRole('button', { name: /menu/i }).first().click(),
  list: (page) => page.getByRole('button', { name: /sort|filter/i }).first().click(),
  product: (page) => page.getByRole('radio', { name: /^11/ }).first().check({ force: true }),
  bag: (page) => page.getByRole('main').getByRole('button', { name: 'Save for later' }).first().click(),
  checkout: (page) => page.getByRole('textbox', { name: /email/i }).first().click(),
};

const PAGES: [string, string][] = [
  ['home', '/'], ['list', '/men'], ['product', TEST_PRODUCT], ['bag', '/bag'], ['checkout', '/checkout'],
];

async function measure(page: Page, name: string, path: string): Promise<Vitals> {
  await throttle(page);
  await page.goto(path, { waitUntil: 'load' });
  await page.getByRole('main').waitFor();
  await page.waitForLoadState('networkidle');
  await page.waitForTimeout(1000);
  const loaded = await page.evaluate(() => (window as unknown as { __vitals: Vitals }).__vitals);
  await INTERACTIONS[name]?.(page);
  await page.waitForTimeout(1500);
  const after = await page.evaluate(() => (window as unknown as { __vitals: Vitals }).__vitals);
  return { lcp: loaded.lcp, cls: after.cls, inp: after.inp };
}

const median = (values: number[]) => [...values].sort((a, b) => a - b)[Math.floor(values.length / 2)] ?? 0;

test('page speed on a throttled phone', async ({ browser }) => {
  liveTestProduct();
  const results: Record<string, Vitals> = {};
  try {
    for (const [name, path] of PAGES) {
      const runs: Vitals[] = [];
      for (let i = 0; i < 3; i += 1) {
        // A fresh visitor each time (empty cache), with one shoe in the bag for the bag and checkout pages.
        const context = await browser.newContext({ viewport: { width: 412, height: 915 }, isMobile: true, hasTouch: true });
        const page = await context.newPage();
        if (name === 'bag' || name === 'checkout') {
          await page.goto(TEST_PRODUCT);
          await page.getByRole('radio', { name: /^11/ }).first().check({ force: true });
          await page.getByRole('button', { name: 'Add to bag' }).click();
          await expect(page.getByRole('dialog', { name: 'Added to your bag' })).toBeVisible();
          // The cache from this visit is kept: a real shopper reaches the bag from a product page.
        }
        await page.addInitScript(OBSERVE);
        runs.push(await measure(page, name, path));
        await context.close();
      }
      results[name] = {
        lcp: Math.round(median(runs.map((r) => r.lcp))),
        inp: Math.round(median(runs.map((r) => r.inp))),
        cls: Number(median(runs.map((r) => r.cls)).toFixed(3)),
      };
      process.stdout.write(`${name.padEnd(9)} LCP ${results[name].lcp} ms  INP ${results[name].inp} ms  CLS ${results[name].cls}\n`);
    }
  } finally {
    retireTestProduct();
  }
  writeFileSync('test-results/speed.json', JSON.stringify(results, null, 2));
  for (const [name, v] of Object.entries(results)) {
    expect.soft(v.lcp, `${name} LCP`).toBeLessThan(2500);
    expect.soft(v.inp, `${name} INP`).toBeLessThan(200);
    expect.soft(v.cls, `${name} CLS`).toBeLessThan(0.1);
  }
});
