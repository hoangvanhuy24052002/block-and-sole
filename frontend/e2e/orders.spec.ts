import { expect, test } from '@playwright/test';
import { resetRateLimits, shoot } from './helpers';

/**
 * Phase 6 against the running stack: order history and guest order tracking, using the demo orders the
 * dev seeder creates for the demo customer (BS-DEMO0001 confirmed, BS-DEMO0002 shipped, BS-DEMO0003 delivered).
 */
const CUSTOMER = 'demo.customer@blockandsole.test';
const DEMO_PASSWORD = process.env.DEMO_PASSWORD ?? 'Sole-demo-2026!';

test.beforeAll(resetRateLimits);

test('the demo customer sees their orders and follows a shipment', async ({ page }) => {
  test.setTimeout(90_000);
  await page.goto('/sign-in');
  await page.getByRole('textbox', { name: 'Email', exact: true }).fill(CUSTOMER);
  await page.getByRole('textbox', { name: 'Password', exact: true }).fill(DEMO_PASSWORD);
  await page.getByRole('button', { name: 'Sign in' }).click();
  await expect(page).toHaveURL(/\/account/);

  await page.goto('/account/orders');
  await expect(page.getByRole('heading', { level: 1, name: 'Orders' })).toBeVisible();
  for (const number of ['BS-DEMO0001', 'BS-DEMO0002', 'BS-DEMO0003']) {
    await expect(page.getByRole('link', { name: new RegExp(number) })).toBeVisible();
  }
  await shoot(page, 'phase6-orders');

  await page.getByRole('link', { name: /BS-DEMO0002/ }).click();
  await expect(page.getByRole('heading', { level: 1, name: 'Order BS-DEMO0002' })).toBeVisible();
  await expect(page.getByRole('link', { name: /Track with Canada Post/ })).toHaveAttribute('href', /^https:\/\/www\.canadapost-postescanada\.ca\//);
  await expect(page.getByRole('button', { name: 'Cancel order' })).toHaveCount(0); // shipped: too late to cancel
  await shoot(page, 'phase6-order-detail');

  // The invoice is a real PDF.
  const download = page.waitForEvent('download');
  await page.getByRole('button', { name: 'Download invoice' }).click();
  expect((await download).suggestedFilename()).toBe('invoice-BS-DEMO0002.pdf');

  // A confirmed order can still be cancelled: the dialog explains the refund; keep it this time.
  await page.goto('/account/orders/BS-DEMO0001');
  await page.getByRole('button', { name: 'Cancel order' }).click();
  const dialog = page.getByRole('dialog', { name: 'Cancel this order?' });
  await expect(dialog).toContainText('refund');
  await dialog.getByRole('button', { name: 'Keep order' }).click();
  await expect(dialog).toBeHidden();
});

test('a guest tracks an order with its number and email', async ({ page }) => {
  await page.goto('/');
  await page.getByRole('contentinfo').getByRole('link', { name: 'Track an order' }).click();
  await expect(page.getByRole('heading', { level: 1, name: 'Track your order' })).toBeVisible();
  await shoot(page, 'phase6-track-order');

  await page.getByLabel('Order number').fill('BS-DEMO0002');
  await page.getByRole('textbox', { name: 'Email', exact: true }).fill('someone.else@example.com');
  await page.getByRole('button', { name: 'Find my order' }).click();
  await expect(page.getByRole('main').getByRole('alert')).toContainText('couldn\'t find an order');

  await page.getByRole('textbox', { name: 'Email', exact: true }).fill(CUSTOMER.toUpperCase());
  await page.getByRole('button', { name: 'Find my order' }).click();
  await expect(page.getByRole('heading', { level: 1, name: 'Order BS-DEMO0002' })).toBeVisible();
  await expect(page.getByText('Canada Post · On its way')).toBeVisible();
  await shoot(page, 'phase6-track-result');
});
