import { expect, test, type Page } from '@playwright/test';
import { createAdmin, signInWithNewTwoStep } from './admin-helpers';
import {
  clearCatalogueCache, expectAccessible, liveTestProduct, PASSWORD, resetRateLimits, retireTestProduct, shoot, sql, sqlRows, TEST_PRODUCT,
} from './helpers';

test.beforeEach(resetRateLimits);

/**
 * Phase 13a against the running stack: an administrator schedules a members-only release with a limit of one
 * pair, a customer sets a reminder from the countdown, the server clock opens the sale and emails the reminder,
 * and the second pair is refused. Draws come in 13b.
 */

const MAILPIT = process.env.MAILPIT_URL ?? 'http://localhost:8025';
const STYLE = 'E2E-BAG-BLK';
const PRODUCT_URL = `${TEST_PRODUCT}?colour=${STYLE}`;

async function shootClean(page: Page, name: string) {
  const close = page.getByRole('button', { name: 'Dismiss notification' });
  while (await close.count() > 0) await close.first().click();
  await shoot(page, name);
}

/** Removes releases, reminders and release counts left by earlier runs on the test colourway. */
function clearRelease() {
  sql(`
    DELETE FROM release_purchase WHERE release_id IN
      (SELECT r.id FROM product_release r JOIN colourway c ON c.id = r.colourway_id WHERE c.style_code = '${STYLE}');
    DELETE FROM stock_alert WHERE colourway_id = (SELECT id FROM colourway WHERE style_code = '${STYLE}');
    DELETE FROM product_release WHERE colourway_id = (SELECT id FROM colourway WHERE style_code = '${STYLE}');`);
  clearCatalogueCache();
}

test('a members-only release: schedule, remind, open on the server clock and keep to the limit', async ({ page, browser }) => {
  test.setTimeout(300_000);
  const stamp = Date.now();
  const email = `e2e-release-${stamp}@blockandsole.test`;
  const adminEmail = `e2e-release-admin-${stamp}@blockandsole.test`;
  const errors: string[] = [];
  page.on('console', (m) => {
    if (m.type() === 'error') errors.push(m.text());
  });

  liveTestProduct();
  clearRelease();
  try {
    // An administrator schedules the black colourway two days out: one pair per customer, members only.
    const staffContext = await browser.newContext({ baseURL: test.info().project.use.baseURL });
    const admin = await staffContext.newPage();
    await createAdmin(admin, adminEmail);
    await signInWithNewTwoStep(admin, adminEmail);
    await admin.getByRole('navigation', { name: 'Admin' }).getByRole('link', { name: 'Releases', exact: true }).click();
    await expect(admin.getByRole('heading', { level: 1, name: 'Releases' })).toBeVisible();
    await admin.getByRole('button', { name: 'Schedule release' }).click();
    const dialog = admin.getByRole('dialog');
    await dialog.getByLabel('Find a colourway').fill(STYLE);
    await dialog.getByRole('button', { name: 'Search', exact: true }).click();
    await dialog.getByRole('button', { name: /Night Black · E2E-BAG-BLK/ }).click();
    const when = new Date(Date.now() + 2 * 86_400_000);
    when.setMinutes(0, 0, 0);
    const pad = (n: number) => String(n).padStart(2, '0');
    await dialog.getByLabel(/^Release time/).fill(
      `${when.getFullYear()}-${pad(when.getMonth() + 1)}-${pad(when.getDate())}T${pad(when.getHours())}:00`);
    await dialog.getByRole('button', { name: 'Save' }).click();
    await expect(admin.getByText('Release saved.')).toBeVisible();
    await expect(admin.getByRole('cell', { name: 'Testline Bag Test Runner' })).toBeVisible();
    await shootClean(admin, 'admin-releases');
    await staffContext.close();

    // The release calendar opens with it.
    await page.goto('/releases');
    await expect(page.getByText('Next release')).toBeVisible();
    await expect(page.getByRole('heading', { name: 'Bag Test Runner' }).first()).toBeVisible();
    await shootClean(page, 'releases-calendar');

    // A guest sees the countdown, no bag button, and is asked to sign in.
    await page.goto(PRODUCT_URL);
    const panel = page.getByRole('region', { name: 'Release' });
    await expect(panel.getByText('Upcoming')).toBeVisible();
    await expect(panel.getByText('Limit 1 pair per customer')).toBeVisible();
    await expect(page.getByRole('button', { name: /Add to bag|Select size/ })).toHaveCount(0);
    await shootClean(page, 'product-release-countdown');

    // A new customer signs up, confirms, and sets a reminder (Notify me sends a visitor to sign in and back).
    await page.goto('/register');
    await page.getByLabel('First name').fill('Jordan');
    await page.getByLabel('Last name').fill('Release');
    await page.getByRole('textbox', { name: 'Email', exact: true }).fill(email);
    await page.getByRole('textbox', { name: 'Password', exact: true }).fill(PASSWORD);
    await page.getByRole('button', { name: 'Create account' }).click();
    await expect(page.getByRole('main').getByRole('status')).toContainText('Check your inbox');
    sql(`UPDATE app_user SET email_verified_at = now() WHERE email = '${email}'`);
    await page.goto(PRODUCT_URL);
    await page.getByRole('region', { name: 'Release' }).getByRole('button', { name: 'Notify me' }).click();
    await expect(page).toHaveURL(/sign-in/);
    await page.getByRole('textbox', { name: 'Email', exact: true }).fill(email);
    await page.getByRole('textbox', { name: 'Password', exact: true }).fill(PASSWORD);
    await page.getByRole('button', { name: 'Sign in' }).click();
    await expect(page.getByRole('button', { name: 'Reminder set' })).toBeVisible();
    await expect(page.getByText('We will email you when it opens.')).toBeVisible();

    await page.goto('/account/reminders');
    await expect(page.getByRole('link', { name: 'Testline Bag Test Runner' })).toBeVisible();
    await shootClean(page, 'account-reminders');

    // Buying early is refused by the API, not only hidden.
    const early = await page.request.post('/api/v1/cart/items', {
      data: { sku: `${STYLE}-10`, quantity: 1 },
      headers: { 'X-XSRF-TOKEN': (await page.context().cookies()).find((c) => c.name === 'XSRF-TOKEN')?.value ?? '' },
    });
    expect(early.status()).toBe(409);
    expect((await early.json()).code).toBe('RELEASE_CLOSED');

    // The release time passes (moved in the database); the job emails the reminder.
    sql(`UPDATE product_release SET release_at = now() - INTERVAL '1 minute'
         WHERE colourway_id = (SELECT id FROM colourway WHERE style_code = '${STYLE}')`);
    clearCatalogueCache();
    await expect.poll(async () => {
      const search = await page.request.get(`${MAILPIT}/api/v1/search`, { params: { query: `to:"${email}" subject:"Out now"` } });
      return ((await search.json()) as { messages: unknown[] }).messages.length;
    }, { timeout: 60_000, intervals: [2000] }).toBe(1);

    // On sale: one pair goes in the bag; a second size is over the limit.
    await page.goto(PRODUCT_URL);
    await expect(page.getByRole('region', { name: 'Release' }).getByText('Available')).toBeVisible();
    await page.getByRole('radio', { name: /^10/ }).check({ force: true });
    await page.getByRole('button', { name: 'Add to bag' }).click();
    await expect(page.getByRole('dialog', { name: 'Added to your bag' })).toBeVisible();
    await page.keyboard.press('Escape');
    await page.getByRole('radio', { name: /^11/ }).check({ force: true });
    await page.getByRole('button', { name: 'Add to bag' }).click();
    await expect(page.getByText(/limited to 1 pair per customer/)).toBeVisible();
    await shootClean(page, 'product-release-open');

    expect(sqlRows(`SELECT sent_at IS NOT NULL FROM stock_alert a JOIN app_user u ON u.id = a.user_id WHERE u.email = '${email}'`))
      .toEqual(['t']);
    await expectAccessible(page);
    expect(errors.filter((e) => !/409|Failed to load resource/.test(e))).toEqual([]);
  } finally {
    clearRelease();
    retireTestProduct();
  }
});
