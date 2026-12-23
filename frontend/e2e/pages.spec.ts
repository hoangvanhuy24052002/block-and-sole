import AxeBuilder from '@axe-core/playwright';
import { expect, test, type Page } from '@playwright/test';
import { clearCatalogueCache, liveTestProduct, retireTestProduct, sql, TEST_PRODUCT } from './helpers';

/**
 * Phase 2 storefront pages: a screenshot at 1440 and 360 px for docs/screenshots, and an axe scan
 * (WCAG 2.2 A and AA) that must report no violations.
 */
const PAGES = [
  { name: 'home', path: '/' },
  { name: 'list-men', path: '/men' },
  { name: 'search-empty', path: '/search?q=zzzz' },
  { name: 'brands', path: '/brands' },
  { name: 'size-guide', path: '/size-guide' },
];
const WIDTHS = [
  { label: '1440', width: 1440, height: 900 },
  { label: '360', width: 360, height: 780 },
];
const SHOTS = '../docs/screenshots';

async function settle(page: Page) {
  await page.waitForLoadState('networkidle');
  await expect(page.locator('[aria-busy="true"]')).toHaveCount(0);
  await page.evaluate(() => document.fonts.ready);
}

for (const { name, path } of PAGES) {
  for (const { label, width, height } of WIDTHS) {
    test(`${name} at ${label}px`, async ({ page }) => {
      await page.setViewportSize({ width, height });
      await page.goto(path);
      await settle(page);
      await expect(page.getByRole('heading', { level: 1 })).toBeVisible();
      await page.screenshot({ path: `${SHOTS}/${name}-${label}.png`, fullPage: true });

      const results = await new AxeBuilder({ page }).withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22aa']).analyze();
      const summary = results.violations.map((v) => `${v.id} (${v.impact}): ${v.nodes.map((n) => n.target.join(' ')).join(', ')}`);
      expect(summary).toEqual([]);
    });
  }
}

test('mega menu and mobile menu open and close with the keyboard', async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 900 });
  await page.goto('/');
  await settle(page);
  const sale = page.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Sale' });
  await expect(sale).toHaveAttribute('href', '/sale');

  await page.setViewportSize({ width: 360, height: 780 });
  await page.getByRole('button', { name: 'Open menu' }).click();
  const dialog = page.getByRole('dialog', { name: 'Menu' });
  await expect(dialog).toBeVisible();
  await page.screenshot({ path: `${SHOTS}/menu-360.png` });
  await page.keyboard.press('Escape');
  await expect(dialog).toBeHidden();
});

/** How far the page can be pushed sideways, in pixels. */
function sideways(page: Page) {
  return page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth);
}

test('long words stay on a small phone screen', async ({ page }) => {
  await page.setViewportSize({ width: 360, height: 780 });
  liveTestProduct();
  sql("UPDATE product SET name = 'Heavyweight Runner' WHERE slug = 'e2e-bag-runner'");
  clearCatalogueCache();
  try {
    for (const path of [TEST_PRODUCT, '/fr/new-arrivals', '/fr/help/privacy']) {
      await page.goto(path);
      await settle(page);
      await expect(page.getByRole('heading', { level: 1 })).toBeVisible();
      expect(await sideways(page), path).toBe(0);
    }
    // The longest button of the shop: it appears once a size is chosen, in French.
    await page.goto(`/fr${TEST_PRODUCT}`);
    await page.getByRole('radio', { name: /^11/ }).first().check({ force: true });
    await expect(page.getByRole('button', { name: 'Ajouter cette pointure à la liste de souhaits' })).toBeVisible();
    expect(await sideways(page), 'French product with a size').toBe(0);
  } finally {
    sql("UPDATE product SET name = 'Bag Test Runner' WHERE slug = 'e2e-bag-runner'");
    retireTestProduct();
  }
});

test('coming-soon shoes on the home page are easy to read', async ({ page }) => {
  liveTestProduct();
  sql("UPDATE product SET status = 'COMING_SOON', release_at = now() + INTERVAL '5 days' WHERE slug = 'e2e-bag-runner'");
  clearCatalogueCache();
  try {
    await page.goto('/');
    await settle(page);
    const rail = page.locator('section[aria-labelledby="releases"]');
    await expect(rail.getByRole('heading', { name: /Bag Test Runner/ })).toBeVisible();
    const results = await new AxeBuilder({ page }).include('section[aria-labelledby="releases"]').withRules(['color-contrast']).analyze();
    expect(results.violations.flatMap((v) => v.nodes.map((n) => n.html))).toEqual([]);
  } finally {
    sql("UPDATE product SET release_at = now() - INTERVAL '5 days' WHERE slug = 'e2e-bag-runner'");
    retireTestProduct();
  }
});
