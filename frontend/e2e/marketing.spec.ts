import { expect, test, type Page } from '@playwright/test';
import { createAdmin, signInWithNewTwoStep } from './admin-helpers';
import {
  TEST_PRODUCT, expectAccessible, liveTestProduct, resetRateLimits, retireTestProduct, shoot, sql, sqlRows,
} from './helpers';

/**
 * Phase 10a against the running stack: an administrator edits store settings, runs an automatic promotion that a
 * guest's bag picks up, adds a homepage banner and an FAQ answer, and the storefront shows each change. Everything
 * the test adds is removed at the end and the settings it changes are put back.
 */

const PROMOTION = 'E2E spring event';
const BANNER = 'E2E weekend banner';
const QUESTION = 'E2E: can I change my delivery address?';
let saved: Array<{ key: string; value: string }> = [];

test.beforeAll(() => {
  resetRateLimits();
  liveTestProduct();
  saved = sqlRows("SELECT setting_key, value FROM setting WHERE setting_key IN ('store.phone', 'social.instagram')")
    .map((row) => {
      const [key = '', value = ''] = row.split('|');
      return { key, value };
    });
});

test.afterAll(() => {
  for (const { key, value } of saved) {
    sql(`UPDATE setting SET value = '${value.replaceAll("'", "''")}' WHERE setting_key = '${key}'`);
  }
  sql(`DELETE FROM promotion_target WHERE promotion_id IN (SELECT id FROM promotion WHERE name = '${PROMOTION}');
       UPDATE promotion SET active = FALSE WHERE name = '${PROMOTION}';
       DELETE FROM promotion WHERE name = '${PROMOTION}' AND NOT EXISTS (SELECT 1 FROM customer_order o WHERE o.promotion_id = promotion.id);
       DELETE FROM content_section WHERE headline = '${BANNER}';
       DELETE FROM faq_entry WHERE question = '${QUESTION.replaceAll("'", "''")}';`);
  retireTestProduct();
});

function nav(page: Page, name: string) {
  return page.getByRole('navigation', { name: 'Admin' }).getByRole('link', { name, exact: true }).click();
}

async function closeToasts(page: Page) {
  const close = page.getByRole('button', { name: 'Dismiss notification' });
  while (await close.count() > 0) await close.first().click();
}

test('an administrator runs settings, a promotion, the homepage and help content (Phase 10a)', async ({ page, context }) => {
  test.setTimeout(180_000);
  const email = `e2e-marketing-${Date.now()}@example.com`;
  await createAdmin(page, email);
  await signInWithNewTwoStep(page, email);
  await expect(page.getByRole('heading', { level: 1 })).toBeVisible();

  // Settings: a phone number and an Instagram page show in the storefront footer.
  await nav(page, 'Settings');
  await expect(page.getByRole('heading', { level: 1, name: 'Settings' })).toBeVisible();
  await expect(page.getByText('Connected in test mode.').or(page.getByText('Not set up. Checkout cannot take payments.'))).toBeVisible();
  await page.getByLabel('Instagram').fill('http://insecure.example');
  await page.getByRole('button', { name: 'Save settings' }).click();
  await expect(page.getByText('Use an address starting with https://')).toBeVisible();
  await page.getByLabel('Instagram').fill('https://www.instagram.com/blockandsole.test');
  await page.getByLabel('Phone').fill('+1 416 555 0100');
  await page.getByRole('button', { name: 'Save settings' }).click();
  await expect(page.getByText('2 settings saved.')).toBeVisible();
  await closeToasts(page);
  await shoot(page, 'admin-settings');

  // A promotion limited to the test shoe, found with the picker.
  await nav(page, 'Promotions');
  await page.getByRole('link', { name: 'New promotion' }).click();
  await page.getByLabel(/^Name(?! \(French\))/).fill(PROMOTION);
  await page.getByLabel(/^Percentage off/).fill('15');
  await page.getByLabel('Find a').selectOption('PRODUCT');
  await page.getByLabel('Search by name').fill('Bag Test Runner');
  await page.getByRole('button', { name: /^Include .*Bag Test Runner/ }).click();
  await expect(page.getByRole('button', { name: /^Remove .*Bag Test Runner/ })).toBeVisible();
  await page.getByRole('button', { name: 'Save' }).click();
  await expect(page.getByText(`Promotion ${PROMOTION} saved.`)).toBeVisible();
  await expect(page).toHaveURL(/\/admin\/promotions\/\d+$/);
  await closeToasts(page);
  await shoot(page, 'admin-promotion-editor');
  await nav(page, 'Promotions');
  await expect(page.getByRole('table', { name: 'Promotions' }).getByRole('link', { name: PROMOTION })).toBeVisible();
  await shoot(page, 'admin-promotions');
  await nav(page, 'Coupons');
  await expect(page.getByRole('heading', { level: 1, name: 'Coupons' })).toBeVisible();
  await shoot(page, 'admin-coupons');

  // A homepage banner with a button to the sale.
  await nav(page, 'Homepage');
  await page.getByRole('button', { name: 'Add a section' }).click();
  await page.getByRole('dialog', { name: 'Add a section' }).getByRole('button', { name: /^Banner/ }).click();
  const bannerForm = page.getByRole('dialog', { name: 'New Banner' });
  await bannerForm.getByLabel(/^Headline(?! \(French\))/).fill(BANNER);
  await bannerForm.getByLabel('Button text', { exact: true }).fill('Shop the sale');
  await bannerForm.getByLabel(/^Button link/).fill('https://elsewhere.example');
  await bannerForm.getByRole('button', { name: 'Save' }).click();
  await expect(bannerForm.getByText('Use a store path such as /sale or /men/running.')).toBeVisible();
  await bannerForm.getByLabel(/^Button link/).fill('/sale');
  await bannerForm.getByRole('button', { name: 'Save' }).click();
  const sections = page.getByRole('list', { name: 'Homepage sections in order' });
  await expect(sections.getByText(BANNER)).toBeVisible();
  await page.getByRole('button', { name: `Move ${BANNER} up` }).click();
  await expect(page.getByText('Order saved.').first()).toBeVisible();
  await closeToasts(page);
  await shoot(page, 'admin-homepage');

  // An FAQ answer.
  await nav(page, 'Help & footer');
  await page.getByRole('button', { name: 'Add a question' }).click();
  const faqForm = page.getByRole('dialog', { name: 'Add a question' });
  await faqForm.getByLabel(/^Topic/).selectOption('SHIPPING');
  await faqForm.getByLabel(/^Question(?! \(French\))/).fill(QUESTION);
  await faqForm.getByLabel(/^Answer(?! \(French\))/).fill('Yes, until the order is packed. Contact us with your order number.');
  await faqForm.getByRole('button', { name: 'Save' }).click();
  await expect(page.getByText(QUESTION)).toBeVisible();
  await closeToasts(page);
  await shoot(page, 'admin-help-content');
  await page.getByRole('tab', { name: 'Footer links' }).click();
  await expect(page.getByRole('heading', { name: 'About' })).toBeVisible();
  await expectAccessible(page);

  // The storefront, as a guest in a fresh window: banner, footer details, FAQ, a draft policy page, and the bag.
  const guest = await context.browser()?.newContext({ baseURL: process.env.BASE_URL ?? 'http://localhost:5173' });
  if (!guest) throw new Error('no browser');
  const shop = await guest.newPage();
  await shop.goto('/');
  const banner = shop.getByRole('region', { name: BANNER });
  await expect(banner).toBeVisible();
  await expect(banner.getByRole('link', { name: 'Shop the sale' })).toHaveAttribute('href', '/sale');
  const footer = shop.getByRole('contentinfo');
  await expect(footer.getByRole('link', { name: '+1 416 555 0100' })).toBeVisible();
  await expect(footer.getByRole('link', { name: /Instagram/ })).toHaveAttribute('href', 'https://www.instagram.com/blockandsole.test');
  await expect(footer.getByRole('link', { name: 'FAQ' })).toHaveAttribute('href', '/help/faq');
  await shoot(shop, 'home-banner');

  await shop.goto('/help/faq');
  await shop.getByText(QUESTION).click();
  await expect(shop.getByText('Yes, until the order is packed.')).toBeVisible();
  await shoot(shop, 'help-faq');
  await shop.goto('/help/returns');
  await expect(shop.getByRole('note')).toContainText('DRAFT: needs legal review');
  await shoot(shop, 'help-policy');

  await shop.goto(TEST_PRODUCT);
  await shop.getByRole('radio', { name: /^11/ }).check({ force: true });
  await shop.getByRole('button', { name: 'Add to bag' }).click();
  await shop.getByRole('dialog', { name: 'Added to your bag' }).getByRole('link', { name: /View bag/ }).click();
  const summary = shop.getByRole('complementary', { name: 'Summary' });
  // 15% of $140.00.
  await expect(summary.getByText(`Offer: ${PROMOTION}`)).toBeVisible();
  await expect(summary).toContainText('−$21.00');
  await shoot(shop, 'bag-promotion');
  await guest.close();

  // Clean-up through the admin: the banner goes, and the promotion, never used by a paid order, is deleted.
  await nav(page, 'Homepage');
  await page.getByRole('button', { name: `Delete ${BANNER}` }).click();
  await page.getByRole('dialog', { name: 'Delete this section?' }).getByRole('button', { name: 'Delete' }).click();
  await expect(page.getByRole('list', { name: 'Homepage sections in order' }).getByText(BANNER)).toHaveCount(0);
  await nav(page, 'Promotions');
  await page.getByRole('link', { name: PROMOTION }).click();
  await page.getByRole('button', { name: 'Delete' }).click();
  await page.getByRole('dialog', { name: 'Delete this promotion?' }).getByRole('button', { name: 'Delete' }).click();
  await expect(page.getByRole('heading', { level: 1, name: 'Promotions' })).toBeVisible();
});
