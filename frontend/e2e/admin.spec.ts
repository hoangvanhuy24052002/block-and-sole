import { expect, test } from '@playwright/test';
import { createAdmin, signInWithNewTwoStep } from './admin-helpers';
import { clearCatalogueCache, PASSWORD, resetRateLimits, shoot, solidPng, sql } from './helpers';

test.beforeAll(resetRateLimits);

/**
 * Phase 7a against the running stack: an administrator signs in with two-step sign-in, manages brands and
 * categories, moderates a reported review and reads the audit log. Everything it creates is deleted again,
 * and the review it hides is restored, so the dev data stays as it was.
 */

test('an administrator manages brands and categories, moderates a review and reads the audit log', async ({ page }) => {
  test.setTimeout(150_000); // a long journey with screenshots and accessibility checks at two widths
  const stamp = Date.now();
  const email = `e2e-admin-${stamp}@blockandsole.test`;
  const brandName = `E2E Brand ${stamp}`;
  const errors: string[] = [];
  page.on('console', (m) => {
    if (m.type() === 'error') errors.push(m.text());
  });
  await createAdmin(page, email);

  await signInWithNewTwoStep(page, email);
  // Administrators land on the Dashboard (Overview comes first, D73).
  await expect(page.getByRole('heading', { level: 1, name: 'Dashboard' })).toBeVisible();
  await expect(page).toHaveURL(/\/admin\/dashboard$/);
  await page.getByRole('navigation', { name: 'Admin' }).getByRole('link', { name: 'Brands' }).click();
  await expect(page.getByRole('heading', { level: 1, name: 'Brands' })).toBeVisible();
  await shoot(page, 'admin-brands');

  // Add a brand; its web address follows the name.
  await page.getByRole('button', { name: 'Add brand' }).click();
  const brandDialog = page.getByRole('dialog', { name: 'Add brand' });
  await brandDialog.getByLabel(/^Name(?! \(French\))/).fill(brandName);
  await expect(brandDialog.getByLabel(/^Web address/)).toHaveValue(`e2e-brand-${stamp}`);
  await brandDialog.getByLabel(/^Description(?! \(French\))/).fill('Made by the admin end-to-end test.');
  await brandDialog.getByRole('button', { name: 'Save' }).click();
  await expect(page.getByText(`${brandName} saved.`)).toBeVisible();
  await page.getByLabel('Search brands').fill(`e2e-brand-${stamp}`);
  await page.getByRole('button', { name: 'Search' }).click();
  const table = page.getByRole('table', { name: 'Brands' });
  await expect(table.getByText(brandName)).toBeVisible();
  await expect(table.getByText('0 live of 0')).toBeVisible();

  // Categories: add a sub-category with the keyboard-friendly controls, then move it.
  await page.getByRole('navigation', { name: 'Admin' }).getByRole('link', { name: 'Categories' }).click();
  await expect(page.getByRole('heading', { level: 1, name: 'Categories' })).toBeVisible();
  await shoot(page, 'admin-categories');
  await page.getByRole('button', { name: 'Add a sub-category to Men' }).click();
  const catDialog = page.getByRole('dialog', { name: 'Add sub-category' });
  await catDialog.getByLabel(/^Name(?! \(French\))/).fill(`E2E Cat ${stamp}`);
  await expect(catDialog.getByText(`Shop address: /men/e2e-cat-${stamp}`)).toBeVisible();
  await catDialog.getByRole('button', { name: 'Save' }).click();
  await expect(page.getByText(`E2E Cat ${stamp} saved.`)).toBeVisible();
  await page.getByRole('button', { name: `Move E2E Cat ${stamp} up` }).click();
  await expect(page.getByText(`E2E Cat ${stamp} moved up.`)).toBeVisible();

  // A reported demo review: hide it with a reason, then restore it.
  sql(`INSERT INTO review_report (review_id, user_id, reason, note)
         SELECT (SELECT min(id) FROM product_review WHERE status = 'PUBLISHED'), id, 'SPAM', 'E2E report ${stamp}'
         FROM app_user WHERE email = '${email}';
       UPDATE product_review SET open_reports = open_reports + 1
         WHERE id = (SELECT min(id) FROM product_review WHERE status = 'PUBLISHED');`);
  await page.getByRole('navigation', { name: 'Admin' }).getByRole('link', { name: 'Reviews' }).click();
  await expect(page.getByText(`“E2E report ${stamp}”`)).toBeVisible();
  await shoot(page, 'admin-reviews');
  const card = page.getByRole('listitem').filter({ hasText: `E2E report ${stamp}` });
  await card.getByRole('button', { name: 'Hide review' }).click();
  const hideDialog = page.getByRole('dialog', { name: 'Hide this review' });
  await hideDialog.getByLabel(/^Reason/).fill('End-to-end test: advertising link');
  await hideDialog.getByRole('button', { name: 'Hide review' }).click();
  await expect(page.getByText('Review hidden.')).toBeVisible();
  await page.getByRole('link', { name: 'Hidden' }).click();
  const hiddenCard = page.getByRole('listitem').filter({ hasText: 'End-to-end test: advertising link' });
  await hiddenCard.getByRole('button', { name: 'Restore' }).click();
  await expect(page.getByText('Review restored.')).toBeVisible();

  // The audit log shows each change with the fields before and after.
  await page.getByRole('navigation', { name: 'Admin' }).getByRole('link', { name: 'Audit log' }).click();
  const log = page.getByRole('table', { name: 'Audit log' });
  await expect(log.getByText(`Created brand ${brandName}`)).toBeVisible();
  await expect(log.getByText(/Hid a review of/).first()).toBeVisible();
  const createdRow = log.getByRole('row').filter({ hasText: `Created brand ${brandName}` });
  await createdRow.getByRole('button', { name: 'Show changes' }).click();
  await expect(page.getByRole('table', { name: `Changes: Created brand ${brandName}` })
    .getByRole('cell', { name: brandName, exact: true })).toBeVisible();
  await shoot(page, 'admin-audit');

  // Clean up through the UI, which also covers deleting.
  await page.getByRole('navigation', { name: 'Admin' }).getByRole('link', { name: 'Categories' }).click();
  await page.getByRole('button', { name: /^Show the \d+ sub-categories of Men$/ }).click();
  await page.getByRole('button', { name: `Delete E2E Cat ${stamp}` }).click();
  await page.getByRole('dialog', { name: 'Delete category?' }).getByRole('button', { name: 'Delete' }).click();
  await expect(page.getByText(`E2E Cat ${stamp} deleted.`)).toBeVisible();
  await page.goto(`/admin/brands?q=e2e-brand-${stamp}`);
  await page.getByRole('button', { name: `Delete ${brandName}` }).click();
  await page.getByRole('dialog', { name: 'Delete brand?' }).getByRole('button', { name: 'Delete' }).click();
  await expect(page.getByText(`${brandName} deleted.`)).toBeVisible();

  // The storefront account menu links to the admin area for staff.
  await page.goto('/');
  await page.getByRole('button', { name: /Account/ }).click();
  await expect(page.getByRole('menuitem', { name: 'Admin' })).toBeVisible();

  expect(errors).toEqual([]);
});

test('an administrator adds a shoe with photos, publishes it, and it appears in the shop', async ({ page }) => {
  test.setTimeout(180_000);
  const stamp = Date.now();
  const email = `e2e-shoe-admin-${stamp}@blockandsole.test`;
  const name = `E2E Shoe ${stamp}`;
  const errors: string[] = [];
  page.on('console', (m) => {
    // Playwright's own recorder fetches the photo previews (blob:), which the built shop's security policy refuses. The shop never does.
    if (m.type() === 'error' && !m.text().startsWith("Connecting to 'blob:")) errors.push(m.text());
  });
  sql("INSERT INTO brand (slug, name) VALUES ('e2e-testline', 'Testline') ON CONFLICT (slug) DO UPDATE SET active = TRUE");
  await createAdmin(page, email);
  await signInWithNewTwoStep(page, email);
  await expect(page.getByRole('heading', { level: 1, name: 'Dashboard' })).toBeVisible();
  await page.getByRole('navigation', { name: 'Admin' }).getByRole('link', { name: 'Products', exact: true }).click();
  await expect(page.getByRole('heading', { level: 1, name: 'Products' })).toBeVisible();
  await shoot(page, 'admin-products');

  // Step 1 creates the draft.
  await page.getByRole('link', { name: 'Add a shoe' }).click();
  await page.getByLabel(/^Product name/).fill(name);
  await page.getByLabel(/^Brand/).selectOption({ label: 'Testline' });
  await page.getByRole('button', { name: 'Save draft and continue' }).click();
  await expect(page.getByText(`${name} saved as a draft.`)).toBeVisible();
  await expect(page).toHaveURL(/step=details/);

  // Step 2: a category and a description.
  await page.getByRole('group', { name: 'Categories' }).getByRole('checkbox').first().check();
  await page.getByLabel(/^Description(?! \(French\))/).fill('A light everyday runner made by the end-to-end test.');
  await page.getByRole('button', { name: 'Save and continue' }).click();
  await expect(page).toHaveURL(/step=colours/);

  // Step 3: one colour with its price.
  await page.getByLabel(/^Colour name/).fill('Signal Yellow');
  await page.getByLabel(/^Style code/).fill(`e2e-${stamp}`);
  await page.getByLabel(/^Filter colour/).selectOption('yellow');
  await page.getByLabel(/^Regular price/).fill('149.99');
  await page.getByRole('button', { name: 'Save', exact: true }).click();
  await expect(page.getByText('Signal Yellow saved.')).toBeVisible();
  await page.getByRole('button', { name: 'Continue' }).click();

  // Step 4: a renamed non-image file is refused; a real photo uploads and becomes primary.
  await expect(page).toHaveURL(/step=images/);
  const picker = page.locator('input[type="file"][multiple]');
  await picker.setInputFiles({ name: 'notes.png', mimeType: 'image/png', buffer: Buffer.from('not really a picture') });
  // The browser cannot tell, so the server checks the bytes and refuses it; nothing is stored.
  const refused = page.getByRole('list', { name: 'Uploads' }).getByRole('listitem').filter({ hasText: 'notes.png' });
  await expect(refused.getByRole('alert')).toBeVisible();
  await refused.getByRole('button', { name: 'Remove notes.png from the uploads' }).click();
  await picker.setInputFiles({ name: 'yellow.png', mimeType: 'image/png', buffer: solidPng(1200, 1200, [240, 200, 40]) });
  const gallery = page.getByRole('list', { name: 'Photos of Signal Yellow' });
  await expect(gallery.getByText('Primary')).toBeVisible();
  await gallery.getByRole('button', { name: 'Edit details of photo 1' }).click();
  const details = page.getByRole('dialog', { name: 'Photo details' });
  await details.getByLabel(/^Alt text/).fill('Yellow running shoe, side view');
  await details.getByRole('button', { name: 'Save' }).click();
  await expect(gallery.getByText('Yellow running shoe, side view')).toBeVisible();
  await shoot(page, 'admin-product-images');
  await page.getByRole('button', { name: 'Continue' }).click();

  // Step 5: a size run from 9 to 10.
  await page.getByLabel(/^From/).selectOption('9');
  await page.getByLabel(/^To/).selectOption('10');
  await page.getByRole('button', { name: 'Add sizes' }).click();
  await expect(page.getByText('Sizes added to Signal Yellow.')).toBeVisible();
  await expect(page.getByRole('cell', { name: `E2E-${stamp}-9`, exact: true })).toBeVisible();
  await page.getByRole('button', { name: 'Continue' }).click();

  // Step 6: stock at the online warehouse.
  await page.getByRole('textbox', { name: '9', exact: true }).fill('6');
  await page.getByRole('button', { name: 'Save 1 change' }).click();
  await expect(page.getByText('Stock saved for Signal Yellow.')).toBeVisible();
  await page.getByRole('button', { name: 'Continue' }).click();

  // Step 7: the checklist is complete, so it publishes.
  await expect(page.getByText('Everything needed to publish is in place.')).toBeVisible();
  await shoot(page, 'admin-product-review');
  await page.getByRole('button', { name: 'Publish', exact: true }).click();
  await expect(page.getByText(`${name} is live in the shop.`)).toBeVisible();

  // The shop shows it on the next load.
  await page.goto(`/products/e2e-shoe-${stamp}`);
  await expect(page.getByRole('heading', { level: 1, name })).toBeVisible();
  await expect(page.getByRole('img', { name: 'Yellow running shoe, side view' }).first()).toBeVisible();

  // Archive it again so the dev shop shows only real products.
  await page.goto('/admin/products?q=' + `e2e-shoe-${stamp}`);
  await page.getByRole('link', { name }).click();
  await page.getByRole('button', { name: 'Archive' }).click();
  await page.getByRole('dialog', { name: 'Archive this product?' }).getByRole('button', { name: 'Archive' }).click();
  await expect(page.getByText(`${name} archived.`)).toBeVisible();
  clearCatalogueCache();

  // The only error is the refused fake photo (the browser logs every failed request).
  expect(errors).toEqual(['Failed to load resource: the server responded with a status of 422 (Unprocessable Entity)']);
});

test('a customer cannot open the admin area', async ({ page }) => {
  const email = `e2e-noadmin-${Date.now()}@blockandsole.test`;
  await page.goto('/register');
  await page.getByLabel('First name').fill('Robin');
  await page.getByLabel('Last name').fill('Stone');
  await page.getByRole('textbox', { name: 'Email', exact: true }).fill(email);
  await page.getByRole('textbox', { name: 'Password', exact: true }).fill(PASSWORD);
  await page.getByRole('button', { name: 'Create account' }).click();
  await expect(page.getByRole('main').getByRole('status')).toContainText('Check your inbox');
  await page.goto('/sign-in?next=%2Fadmin');
  await page.getByRole('textbox', { name: 'Email', exact: true }).fill(email);
  await page.getByRole('textbox', { name: 'Password', exact: true }).fill(PASSWORD);
  await page.getByRole('button', { name: 'Sign in' }).click();
  await expect(page.getByRole('heading', { level: 1, name: 'No access' })).toBeVisible();
});
