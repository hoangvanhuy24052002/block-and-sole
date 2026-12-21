import { readFileSync } from 'node:fs';
import { expect, test, type Page } from '@playwright/test';
import { createAdmin, signInWithNewTwoStep } from './admin-helpers';
import { TEST_PRODUCT, expectAccessible, liveTestProduct, resetRateLimits, retireTestProduct, shoot } from './helpers';

/**
 * Phase 10b against the running stack: an administrator lands on the dashboard and issues an e-gift card; the code
 * is read from the recipient's email in Mailpit; a guest checks the balance and pays a whole order with it (no card
 * payment, so this runs without Stripe keys); the card's ledger shows the order; a report downloads as CSV.
 */

const MAILPIT = process.env.MAILPIT_URL ?? 'http://localhost:8025';
const CODE = /[2-9A-HJ-NP-Z]{4}-[2-9A-HJ-NP-Z]{4}-[2-9A-HJ-NP-Z]{4}-[2-9A-HJ-NP-Z]{4}/;

test.beforeAll(() => {
  resetRateLimits();
  liveTestProduct();
});

test.afterAll(() => {
  retireTestProduct();
});

function nav(page: Page, name: string) {
  return page.getByRole('navigation', { name: 'Admin' }).getByRole('link', { name, exact: true }).click();
}

async function closeToasts(page: Page) {
  const close = page.getByRole('button', { name: 'Dismiss notification' });
  while (await close.count() > 0) await close.first().click();
}

/** The gift card code in the newest gift card email to `to`. */
async function codeFromEmail(page: Page, to: string): Promise<string> {
  let code: string | undefined;
  await expect.poll(async () => {
    const search = await page.request.get(`${MAILPIT}/api/v1/search`, { params: { query: `to:"${to}" subject:"gift card"` } });
    const found = (await search.json()) as { messages: Array<{ ID: string }> };
    const id = found.messages[0]?.ID;
    if (!id) return false;
    const message = (await (await page.request.get(`${MAILPIT}/api/v1/message/${id}`)).json()) as { Text: string };
    code = CODE.exec(message.Text)?.[0];
    return Boolean(code);
  }, { timeout: 30_000, intervals: [1000] }).toBe(true);
  if (!code) throw new Error(`No gift card email reached ${to}`);
  return code;
}

test('an administrator issues a gift card that pays for a whole order, and reads the dashboard (Phase 10b)', async ({ page, browser }) => {
  test.setTimeout(240_000);
  const email = `e2e-giftcards-${Date.now()}@example.com`;
  const recipient = `e2e-gift-recipient-${Date.now()}@example.com`;
  await createAdmin(page, email);
  await signInWithNewTwoStep(page, email);

  // Administrators land on the dashboard.
  await expect(page).toHaveURL(/\/admin\/dashboard$/);
  await expect(page.getByRole('heading', { level: 1, name: 'Dashboard' })).toBeVisible();
  await expect(page.getByRole('region', { name: 'Sales' }).getByRole('listitem')).toHaveCount(5);
  await expect(page.getByRole('region', { name: 'Work waiting' }).getByRole('listitem')).toHaveCount(5);
  await expect(page.getByRole('img', { name: /Bar chart of net sales/ })).toBeVisible();
  await shoot(page, 'admin-dashboard');

  // Issue a $300 card: the code goes only to the recipient.
  await nav(page, 'Gift cards');
  await expect(page.getByRole('heading', { level: 1, name: 'Gift cards' })).toBeVisible();
  await page.getByRole('button', { name: 'Issue gift card' }).click();
  const dialog = page.getByRole('dialog', { name: 'Issue a gift card' });
  await dialog.getByLabel(/^Amount/).fill('300');
  await dialog.getByLabel(/^Recipient name/).fill('Robin');
  await dialog.getByLabel(/^Recipient email/).fill(recipient);
  await dialog.getByLabel(/^Reason/).fill('E2E goodwill test');
  await dialog.getByRole('button', { name: 'Issue and email' }).click();
  await expect(page.getByRole('heading', { level: 1, name: /^Gift card ····[2-9A-HJ-NP-Z]{4}$/ })).toBeVisible();
  const code = await codeFromEmail(page, recipient);
  await expect(page.getByRole('heading', { level: 1 })).toHaveText(`Gift card ····${code.slice(-4)}`);
  await expect(page.locator('main')).not.toContainText(code);
  const cardUrl = page.url();

  // A guest checks the balance, then pays the whole order with the card.
  const guestContext = await browser.newContext({ baseURL: test.info().project.use.baseURL });
  const guest = await guestContext.newPage();
  await guest.goto('/gift-cards');
  await expect(guest.getByRole('heading', { level: 1, name: 'Gift cards' })).toBeVisible();
  await shoot(guest, 'gift-cards');
  await guest.goto('/gift-cards/balance');
  await guest.getByRole('textbox', { name: /Gift card code/ }).fill(code.toLowerCase());
  await guest.getByRole('button', { name: 'Check balance' }).click();
  await expect(guest.getByText('$300.00')).toBeVisible();
  await shoot(guest, 'gift-card-balance');

  await guest.goto(TEST_PRODUCT);
  await guest.getByRole('radio', { name: /^11/ }).check({ force: true });
  await guest.getByRole('button', { name: 'Buy now' }).click();
  await expect(guest.getByRole('heading', { level: 1, name: 'Checkout' })).toBeVisible();
  await guest.getByRole('textbox', { name: 'Email', exact: true }).fill(`e2e-gift-buyer-${Date.now()}@example.com`);
  await guest.getByLabel('First name').fill('Sam');
  await guest.getByLabel('Last name').fill('Rivers');
  await guest.getByRole('textbox', { name: /Street address|Address line 1/ }).fill('1 King St W');
  await guest.getByRole('textbox', { name: /City/ }).fill('Toronto');
  await guest.getByRole('combobox', { name: /Province/ }).selectOption('ON');
  await guest.getByRole('textbox', { name: /Postal code/ }).fill('M5H 1A1');
  const summary = guest.getByRole('complementary', { name: 'Summary' });
  await expect(summary).toContainText('$158.20'); // $140 + 13% HST, free delivery
  await guest.getByRole('textbox', { name: /Gift card code/ }).fill(code);
  await guest.getByRole('button', { name: 'Apply' }).click();
  await expect(summary.getByText(`Gift card ····${code.slice(-4)}`)).toBeVisible();
  await expect(summary.getByText('To pay by card')).toBeVisible();
  await shoot(guest, 'checkout-gift-card');
  await guest.getByRole('button', { name: 'Place order' }).click();
  await expect(guest.getByRole('heading', { name: 'Thanks, Sam. Your order is confirmed.' })).toBeVisible();
  await expect(guest.getByText(`Gift card ····${code.slice(-4)}`)).toBeVisible();
  await expectAccessible(guest);
  await guestContext.close();

  // The ledger shows the order, and the balance is what is left.
  await page.goto(cardUrl);
  await expect(page.getByRole('table', { name: 'Balance history' })).toContainText('Spent on order');
  await expect(page.getByRole('table', { name: 'Balance history' })).toContainText('−$158.20');
  await expect(page.getByRole('list').filter({ hasText: 'Starting value' })).toContainText('$141.80');
  await shoot(page, 'admin-gift-card');

  // Analytics: a report and its CSV file.
  await closeToasts(page);
  await nav(page, 'Analytics');
  await expect(page.getByRole('heading', { level: 1, name: 'Analytics' })).toBeVisible();
  await page.getByRole('combobox', { name: 'Report' }).selectOption('products');
  await expect(page.getByRole('table', { name: 'Sales by product' })).toContainText('Bag Test Runner');
  const download = page.waitForEvent('download');
  await page.getByRole('button', { name: 'Download CSV' }).click();
  const file = await download;
  expect(file.suggestedFilename()).toMatch(/^products-\d{4}-\d{2}-\d{2}-to-\d{4}-\d{2}-\d{2}\.csv$/);
  const csv = readFileSync(await file.path(), 'utf8');
  expect(csv.replace(/^\uFEFF/, '').split('\r\n')[0]).toBe('Product,Brand,Units,Item sales,Share of item sales');
  expect(csv).toContain('Bag Test Runner');
  await shoot(page, 'admin-analytics');
});
