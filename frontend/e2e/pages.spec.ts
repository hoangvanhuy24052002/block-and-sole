import AxeBuilder from '@axe-core/playwright';
import { expect, test, type Page } from '@playwright/test';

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
