import { expect, test, type Page } from '@playwright/test';
import { createAdmin, signInWithNewTwoStep } from './admin-helpers';
import {
  clearCatalogueCache, expectAccessible, liveTestProduct, PASSWORD, resetRateLimits, retireTestProduct, shoot, sql, sqlRows, storeTime, TEST_PRODUCT,
} from './helpers';

test.beforeEach(resetRateLimits);

/**
 * Phase 13b against the running stack: an administrator schedules a draw, a verified member enters with a size,
 * entries close on the server clock, the draw job draws them, the winner is emailed and finds the held pair in
 * the bag, and the staff see the result and the audit trail. The published draw rules are flagged for legal
 * review.
 */

const MAILPIT = process.env.MAILPIT_URL ?? 'http://localhost:8025';
const STYLE = 'E2E-BAG-BLK';
const PRODUCT_URL = `${TEST_PRODUCT}?colour=${STYLE}`;
const RELEASE = `(SELECT r.id FROM product_release r JOIN colourway c ON c.id = r.colourway_id WHERE c.style_code = '${STYLE}')`;

async function shootClean(page: Page, name: string) {
  const close = page.getByRole('button', { name: 'Dismiss notification' });
  while (await close.count() > 0) await close.first().click();
  await shoot(page, name);
}

/** Removes the test colourway's release with its draw entries, held pairs, reminders and release counts. */
function clearRelease() {
  sql(`
    WITH freed AS (
      UPDATE stock_reservation SET status = 'RELEASED', updated_at = now() WHERE status = 'ACTIVE' AND reference IN
        (SELECT 'DRAW-' || id FROM draw_entry WHERE release_id IN ${RELEASE})
      RETURNING variant_id, location_id, quantity, reference),
    back AS (
      UPDATE inventory i SET reserved = i.reserved - f.quantity FROM freed f
      WHERE i.variant_id = f.variant_id AND i.location_id = f.location_id)
    INSERT INTO stock_movement (variant_id, location_id, reserved_change, reason, reference)
    SELECT variant_id, location_id, -quantity, 'RELEASED', reference FROM freed;
    DELETE FROM draw_event WHERE release_id IN ${RELEASE};
    DELETE FROM draw_entry WHERE release_id IN ${RELEASE};
    DELETE FROM release_purchase WHERE release_id IN ${RELEASE};
    DELETE FROM stock_alert WHERE colourway_id = (SELECT id FROM colourway WHERE style_code = '${STYLE}');
    DELETE FROM product_release WHERE colourway_id = (SELECT id FROM colourway WHERE style_code = '${STYLE}');`);
  clearCatalogueCache();
}

test('a release draw: enter with a size, draw on the server clock, the winner pays from the bag', async ({ page, browser }) => {
  test.setTimeout(300_000);
  const stamp = Date.now();
  const email = `e2e-draw-${stamp}@blockandsole.test`;
  const adminEmail = `e2e-draw-admin-${stamp}@blockandsole.test`;
  const errors: string[] = [];
  page.on('console', (m) => {
    if (m.type() === 'error') errors.push(m.text());
  });

  liveTestProduct();
  clearRelease();
  const held = () => sqlRows(`SELECT i.reserved FROM inventory i JOIN product_variant v ON v.id = i.variant_id WHERE v.sku = '${STYLE}-10'`);
  const heldBefore = held();
  try {
    // An administrator schedules the black colourway as a draw: entries open shortly, the draw in two days.
    const staffContext = await browser.newContext({ baseURL: test.info().project.use.baseURL });
    const admin = await staffContext.newPage();
    await createAdmin(admin, adminEmail);
    await signInWithNewTwoStep(admin, adminEmail);
    await admin.getByRole('navigation', { name: 'Admin' }).getByRole('link', { name: 'Releases', exact: true }).click();
    await admin.getByRole('button', { name: 'Schedule release' }).click();
    const dialog = admin.getByRole('dialog');
    await dialog.getByLabel('Find a colourway').fill(STYLE);
    await dialog.getByRole('button', { name: 'Search', exact: true }).click();
    await dialog.getByRole('button', { name: /Night Black · E2E-BAG-BLK/ }).click();
    await dialog.getByRole('radio', { name: /^Draw/ }).check();
    await dialog.getByLabel(/^Entries close and the draw runs/).fill(storeTime(2 * 24 * 60, true));
    await dialog.getByLabel(/^Entries open/).fill(storeTime(5));
    await dialog.getByRole('button', { name: 'Save' }).click();
    await expect(admin.getByText('Release saved.')).toBeVisible();
    await expect(admin.getByText('Entries not open yet')).toBeVisible();

    // Entries open (moved in the database). The calendar marks it as a draw.
    sql(`UPDATE product_release SET entry_opens_at = now() - INTERVAL '1 hour' WHERE id IN ${RELEASE}`);
    clearCatalogueCache();
    await page.goto('/releases');
    await expect(page.getByText('Draw', { exact: true }).first()).toBeVisible();

    // A new member signs up, confirms and enters in size 10.
    await page.goto('/register');
    await page.getByLabel('First name').fill('Robin');
    await page.getByLabel('Last name').fill('Draw');
    await page.getByRole('textbox', { name: 'Email', exact: true }).fill(email);
    await page.getByRole('textbox', { name: 'Password', exact: true }).fill(PASSWORD);
    await page.getByRole('button', { name: 'Create account' }).click();
    await expect(page.getByRole('main').getByRole('status')).toContainText('Check your inbox');
    sql(`UPDATE app_user SET email_verified_at = now() WHERE email = '${email}'`);
    await page.goto(PRODUCT_URL);
    const panel = page.getByRole('region', { name: 'Release draw' });
    await expect(panel.getByText('Entries close and the draw runs')).toBeVisible();
    await expect(page.getByRole('button', { name: /Add to bag/ })).toHaveCount(0);
    await panel.getByRole('link', { name: 'Sign in to enter' }).click();
    await page.getByRole('textbox', { name: 'Email', exact: true }).fill(email);
    await page.getByRole('textbox', { name: 'Password', exact: true }).fill(PASSWORD);
    await page.getByRole('button', { name: 'Sign in' }).click();
    await expect(page).toHaveURL(/colour=E2E-BAG-BLK/);
    await page.getByRole('radio', { name: /^10/ }).check({ force: true });
    await panel.getByRole('button', { name: /Enter the draw in size 10/ }).click();
    await expect(panel.getByText(/You are entered in size 10/)).toBeVisible();
    await expect(panel.getByRole('button', { name: 'Withdraw my entry' })).toBeVisible();
    await shootClean(page, 'product-draw-entry');
    await expectAccessible(page);

    // Buying first-come is refused by the API while the draw runs.
    const xsrf = (await page.context().cookies()).find((c) => c.name === 'XSRF-TOKEN')?.value ?? '';
    const early = await page.request.post('/api/v1/cart/items', { data: { sku: `${STYLE}-10`, quantity: 1 }, headers: { 'X-XSRF-TOKEN': xsrf } });
    expect(early.status()).toBe(409);

    // Entries close (moved in the database); the draw job draws and emails the winner.
    sql(`UPDATE product_release SET release_at = now() - INTERVAL '1 minute' WHERE id IN ${RELEASE}`);
    clearCatalogueCache();
    await expect.poll(async () => {
      const search = await page.request.get(`${MAILPIT}/api/v1/search`, { params: { query: `to:"${email}" subject:"You won the draw"` } });
      return ((await search.json()) as { messages: unknown[] }).messages.length;
    }, { timeout: 90_000, intervals: [2000] }).toBe(1);

    // The winner sees the result and finds the held pair in the bag.
    await page.goto(PRODUCT_URL);
    await expect(page.getByText('You won')).toBeVisible();
    await shootClean(page, 'product-draw-won');
    await page.getByRole('link', { name: 'Go to your bag' }).click();
    await expect(page).toHaveURL(/\/bag$/);
    await expect(page.getByRole('link', { name: /Bag Test Runner/ }).first()).toBeVisible();
    await expect(page.getByText(/Sold by draw/)).toHaveCount(0);
    await expect(page.getByRole('link', { name: /Checkout|Check out/ }).first()).toBeVisible();
    await shootClean(page, 'bag-draw-held');

    // The staff see the result and the audit trail; nobody can pick a winner.
    await admin.goto('/admin/releases?view=live');
    await admin.getByRole('button', { name: /^Draw results for/ }).click();
    const results = admin.getByRole('dialog');
    await expect(results.getByText('Drawn: winners paying, waitlist next')).toBeVisible();
    await expect(results.getByText('Draw run', { exact: true })).toBeVisible();
    await expect(results.getByText('Robin D.', { exact: false }).first()).toBeVisible();
    await expect(results.getByRole('button', { name: 'Run draw' })).toHaveCount(0);
    await shootClean(admin, 'admin-draw-results');
    await expectAccessible(admin);
    await staffContext.close();

    // The published rules say they still need legal review.
    await page.goto('/help/draws');
    await expect(page.getByRole('heading', { level: 1, name: 'Release draw rules' })).toBeVisible();
    await expect(page.getByText(/needs legal review/i)).toBeVisible();
    await shootClean(page, 'help-draw-rules');

    // The console also reports refused requests: only the 409 asked for above is expected.
    expect(sqlRows(`SELECT status FROM draw_entry WHERE release_id IN ${RELEASE}`)).toEqual(['WON']);
    expect(errors.filter((e) => !/status of 409/.test(e))).toEqual([]);

    // A run does not use up the test product: the held pair is free again.
    clearRelease();
    expect(held()).toEqual(heldBefore);
  } finally {
    clearRelease();
    retireTestProduct();
  }
});
