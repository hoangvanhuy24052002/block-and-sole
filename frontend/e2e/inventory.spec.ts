import { expect, test, type Locator, type Page } from '@playwright/test';
import { createAdmin, signInWithNewTwoStep } from './admin-helpers';
import { resetRateLimits, shoot, sql } from './helpers';

test.beforeEach(resetRateLimits);

/**
 * Phase 8 against the running stack: an administrator counts stock, moves some to a store on a transfer that
 * arrives one short, and orders more from a new supplier, receiving it in two deliveries. Each run makes its
 * own draft test shoe and archives it at the end; stock movements are append-only, so they stay in the ledger.
 */

function testShoe(stamp: number) {
  const name = `Stockroom Trainer ${stamp}`;
  const sku = `E2E-STK-${stamp}-9`;
  sql(`
    INSERT INTO brand (slug, name) VALUES ('e2e-testline', 'Testline') ON CONFLICT (slug) DO NOTHING;
    INSERT INTO product (slug, name, brand_id, gender, description, tax_category, release_at, material)
    VALUES ('e2e-stock-${stamp}', '${name}', (SELECT id FROM brand WHERE slug = 'e2e-testline'), 'MEN',
            'Test product for the inventory browser checks.', 'FOOTWEAR_ADULT', now(), 'Mesh');
    INSERT INTO colourway (product_id, style_code, name, filter_colour, regular_price, position)
    SELECT id, 'E2E-STK-${stamp}', 'Slate', 'grey', 130.00, 0 FROM product WHERE slug = 'e2e-stock-${stamp}';
    INSERT INTO product_variant (colourway_id, sku, size_label, size_system, size_sort)
    SELECT id, '${sku}', '9', 'US_M', 1 FROM colourway WHERE style_code = 'E2E-STK-${stamp}';`);
  return { name, sku };
}

function retire(stamp: number) {
  sql(`UPDATE product SET status = 'ARCHIVED', updated_at = now() WHERE slug = 'e2e-stock-${stamp}'`);
}

function nav(page: Page, name: string) {
  return page.getByRole('navigation', { name: 'Admin' }).getByRole('link', { name, exact: true }).click();
}

/** The cell under a column of the stock table, found by its header text. */
async function stockCell(page: Page, row: Locator, header: string) {
  const headers = await page.getByRole('table', { name: 'Stock by size and location' }).locator('thead th').allTextContents();
  return row.getByRole('cell').nth(headers.findIndex((h) => h.trim() === header));
}

test('an administrator adjusts stock, transfers it, and receives a purchase order', async ({ page }) => {
  test.setTimeout(240_000);
  const stamp = Date.now();
  const email = `e2e-inventory-${stamp}@blockandsole.test`;
  const shoe = testShoe(stamp);
  const supplier = `Maple Lasts ${stamp}`;
  const errors: string[] = [];
  page.on('console', (m) => {
    if (m.type() === 'error') errors.push(m.text());
  });
  await createAdmin(page, email);
  await signInWithNewTwoStep(page, email);
  await expect(page.getByRole('heading', { level: 1, name: 'Dashboard' })).toBeVisible();

  // Stock: count 12 pairs into the warehouse.
  await nav(page, 'Stock');
  await expect(page.getByRole('heading', { level: 1, name: 'Stock' })).toBeVisible();
  await expect(page.getByText('Stock value at cost')).toBeVisible();
  await page.getByLabel('Search by product, style code or SKU').fill(shoe.sku);
  await page.getByRole('button', { name: 'Search', exact: true }).click();
  const row = page.getByRole('row').filter({ hasText: shoe.sku });
  await expect(row).toHaveCount(1);
  await row.getByRole('button', { name: `Adjust stock of ${shoe.name} Slate 9` }).click();
  const adjust = page.getByRole('dialog', { name: 'Adjust stock' });
  await adjust.getByLabel(/^Location/).selectOption({ label: 'Mississauga distribution centre (WH-ON-01)' });
  await adjust.getByLabel('Add units').check();
  await adjust.getByLabel(/^Units/).fill('12');
  await expect(adjust.getByText('On hand goes from 0 to 12.')).toBeVisible();
  await adjust.getByLabel(/^Reason/).selectOption({ label: 'Stock count' });
  await adjust.getByLabel(/^Note/).fill('Opening count for the browser check');
  await adjust.getByRole('button', { name: 'Save adjustment' }).click();
  await expect(page.getByText(`Stock of ${shoe.sku} updated.`)).toBeVisible();
  await expect(await stockCell(page, row, 'WH-ON-01')).toHaveText('12');
  await page.evaluate(() => window.scrollTo(0, 0));
  await shoot(page, 'admin-stock');

  await row.getByRole('button', { name: `Stock history of ${shoe.name} Slate 9` }).click();
  const history = page.getByRole('dialog', { name: 'Stock history' });
  await expect(history.getByText('Adjustment · Stock count')).toBeVisible();
  await expect(history.getByText('Opening count for the browser check')).toBeVisible();
  await history.getByRole('button', { name: 'Close' }).click();

  // Transfer 5 to the Queen Street store; it arrives one short.
  await nav(page, 'Transfers');
  await page.getByRole('link', { name: 'New transfer' }).click();
  await page.getByLabel(/^From/).selectOption({ label: 'Mississauga distribution centre (WH-ON-01)' });
  await page.getByLabel(/^To/).selectOption({ label: 'Queen Street West (ST-TOR-01)' });
  await page.getByLabel('Find a size').fill(shoe.name);
  await page.getByRole('button', { name: `Add ${shoe.name} Slate 9` }).click();
  await expect(page.getByText('12 free at the source')).toBeVisible();
  await page.getByLabel(/^Quantity/).fill('5');
  await page.getByRole('button', { name: 'Save draft' }).click();
  await expect(page.getByText(/Transfer TR-\d+ saved\./)).toBeVisible();
  await expect(page).toHaveURL(/\/admin\/transfers\/\d+$/);
  await page.getByRole('button', { name: 'Send transfer' }).click();
  await page.getByRole('dialog', { name: 'Send this transfer?' }).getByRole('button', { name: 'Send transfer' }).click();
  await expect(page.getByText(/The units are in transit\./)).toBeVisible();
  await expect(page.getByRole('heading', { level: 2, name: 'Receive' })).toBeVisible();
  await page.getByLabel(/^Received/).fill('4');
  await expect(page.getByText('1 unit will be recorded as short.')).toBeVisible();
  await shoot(page, 'admin-transfer');
  await page.getByRole('button', { name: 'Receive transfer' }).click();
  await expect(page.getByText(/Transfer TR-\d+ received\./)).toBeVisible();
  await expect(page.getByText('1 short')).toBeVisible();

  // A new supplier, then a purchase order for 6 delivered to the store in two parts.
  await nav(page, 'Suppliers');
  await page.getByRole('button', { name: 'Add supplier' }).click();
  const supplierDialog = page.getByRole('dialog', { name: 'Add supplier' });
  await supplierDialog.getByLabel(/^Name/).fill(supplier);
  await supplierDialog.getByLabel(/^Email/).fill('orders@maple-lasts.test');
  await supplierDialog.getByLabel(/^Lead time/).fill('21');
  await supplierDialog.getByRole('button', { name: 'Save' }).click();
  await expect(page.getByText(`${supplier} saved.`)).toBeVisible();

  await nav(page, 'Purchase orders');
  await page.getByRole('link', { name: 'New purchase order' }).click();
  await page.getByLabel(/^Supplier/).selectOption({ label: supplier });
  await page.getByLabel(/^Deliver to/).selectOption({ label: 'Queen Street West (ST-TOR-01)' });
  await page.getByLabel('Find a size').fill(shoe.sku);
  await page.getByRole('button', { name: `Add ${shoe.name} Slate 9` }).click();
  await page.getByLabel(/^Quantity/).fill('6');
  await page.getByLabel(/^Unit cost/).fill('40.00');
  await expect(page.getByText('Total: $240.00')).toBeVisible();
  await page.getByRole('button', { name: 'Save draft' }).click();
  await expect(page.getByText(/Purchase order PO-\d+ saved\./)).toBeVisible();
  await page.getByRole('button', { name: 'Mark as sent' }).click();
  await page.getByRole('dialog', { name: 'Mark this order as sent?' }).getByRole('button', { name: 'Mark as sent' }).click();
  await expect(page.getByText(/Purchase order PO-\d+ marked as sent\./)).toBeVisible();

  const download = page.waitForEvent('download');
  await page.getByRole('button', { name: 'Download PDF' }).click();
  expect((await download).suggestedFilename()).toMatch(/^PO-\d+\.pdf$/);

  await page.getByLabel(`Units of ${shoe.sku} received now`).fill('2');
  await page.getByRole('button', { name: 'Receive 2 units' }).click();
  await expect(page.getByText(/2 units received on PO-\d+\./)).toBeVisible();
  await expect(page.getByText('Partly received', { exact: true })).toBeVisible();
  await shoot(page, 'admin-purchase-order');
  await page.getByRole('button', { name: 'Receive 4 units' }).click();
  await expect(page.getByText(/4 units received on PO-\d+\./)).toBeVisible();
  await expect(page.getByText('Received', { exact: true }).first()).toBeVisible();

  // Stock now: 12 − 5 = 7 in the warehouse, 4 + 6 = 10 at the store.
  await nav(page, 'Stock');
  await page.getByLabel('Search by product, style code or SKU').fill(shoe.sku);
  await page.getByRole('button', { name: 'Search', exact: true }).click();
  await expect(await stockCell(page, row, 'WH-ON-01')).toHaveText('7');
  await expect(await stockCell(page, row, 'ST-TOR-01')).toHaveText('10');
  await expect(await stockCell(page, row, 'Available')).toHaveText('17');

  await nav(page, 'Locations');
  await expect(page.getByRole('heading', { level: 1, name: 'Locations' })).toBeVisible();
  await shoot(page, 'admin-locations');

  retire(stamp);
  expect(errors).toEqual([]);
});

test('an inventory manager sees stock work but no costs or catalogue', async ({ page }) => {
  test.setTimeout(120_000);
  const stamp = Date.now();
  const email = `e2e-stock-manager-${stamp}@blockandsole.test`;
  await createAdmin(page, email);
  sql(`UPDATE user_role SET role_code = 'INVENTORY_MANAGER' WHERE user_id = (SELECT id FROM app_user WHERE email = '${email}')`);
  await signInWithNewTwoStep(page, email);
  await expect(page.getByRole('heading', { level: 1, name: 'Stock' })).toBeVisible();
  await expect(page).toHaveURL(/\/admin\/stock$/);
  const sidebar = page.getByRole('navigation', { name: 'Admin' });
  for (const name of ['Stock', 'Transfers', 'Purchase orders', 'Suppliers', 'Locations']) {
    await expect(sidebar.getByRole('link', { name, exact: true })).toBeVisible();
  }
  await expect(sidebar.getByRole('link', { name: 'Products' })).toHaveCount(0);
  await expect(page.getByText('Units in transit')).toBeVisible();
  await expect(page.getByText('Stock value at cost')).toHaveCount(0);
  await page.goto('/admin/products');
  await expect(page.getByRole('heading', { level: 1, name: 'No access' })).toBeVisible();
});
