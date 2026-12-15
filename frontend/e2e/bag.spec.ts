import { expect, test, type Page } from '@playwright/test';
import { PASSWORD, TEST_PRODUCT, expectAccessible, linkFromEmail, liveTestProduct, resetRateLimits, retireTestProduct, shoot,
  sql } from './helpers';

/**
 * Phase 4 against the running stack: add to bag, the bag drawer and page, changing colour and size,
 * save for later, and combining a guest bag into the account at sign-in. Needs Docker Compose: a test
 * product is put on sale for these checks and archived again afterwards.
 */
test.beforeAll(() => {
  resetRateLimits();
  liveTestProduct();
});
test.afterAll(retireTestProduct);

function collectErrors(page: Page) {
  const errors: string[] = [];
  page.on('console', (m) => {
    if (m.type() === 'error') errors.push(m.text());
  });
  return errors;
}

async function registerAndConfirm(page: Page, email: string) {
  await page.goto('/register');
  await page.getByLabel('First name').fill('Robin');
  await page.getByLabel('Last name').fill('Hale');
  await page.getByLabel('Email').fill(email);
  await page.getByRole('textbox', { name: 'Password', exact: true }).fill(PASSWORD);
  await page.getByRole('button', { name: 'Create account' }).click();
  await expect(page.getByRole('main').getByRole('status')).toContainText('Check your inbox');
  await page.goto(await linkFromEmail(page, email, 'Confirm your email'));
  await expect(page.getByRole('heading', { level: 1, name: 'Email confirmed' })).toBeVisible();
}

test('a guest fills the bag, edits it, and keeps it after signing in', async ({ page }) => {
  test.setTimeout(90_000); // a long journey with screenshots and accessibility checks at two widths
  const errors = collectErrors(page);
  await page.goto(TEST_PRODUCT);
  await expect(page.getByRole('heading', { level: 1, name: 'Bag Test Runner' })).toBeVisible();
  await expect(page.getByRole('link', { name: 'Bag, 0 items' })).toBeVisible();

  // "Select size" until a size is chosen; sold-out sizes cannot be added.
  await page.getByRole('button', { name: 'Select size' }).click();
  await expect(page.getByText('Choose a size to add it to your bag.')).toBeVisible();
  await page.getByRole('radio', { name: /^9/ }).check({ force: true });
  await expect(page.getByRole('button', { name: 'Sold out' })).toBeDisabled();
  await page.getByRole('radio', { name: /^10/ }).check({ force: true });
  await expect(page.getByText('Only 2 left')).toBeVisible();
  const quantity = page.getByRole('combobox', { name: 'Quantity' });
  await expect(quantity.locator('option')).toHaveCount(2); // only 2 left
  await shoot(page, 'product-add-to-bag');
  await quantity.selectOption('2');
  await page.getByRole('button', { name: 'Add to bag' }).click();

  const drawer = page.getByRole('dialog', { name: 'Added to your bag' });
  await expect(drawer).toBeVisible();
  await expect(drawer.getByText('Quantity 2')).toBeVisible();
  await expectAccessible(page);
  await page.screenshot({ path: '../docs/screenshots/bag-drawer-1440.png' });
  await drawer.getByRole('link', { name: 'View bag (2 items)' }).click();

  await expect(page.getByRole('heading', { level: 1, name: 'Bag' })).toBeVisible();
  await expect(page.getByRole('link', { name: 'Bag, 2 items' })).toBeVisible();
  const summary = page.getByRole('complementary', { name: 'Summary' });
  await expect(summary).toContainText('$280.00');

  // Change colour (the black one is on sale) and size in the edit dialog.
  await page.getByRole('button', { name: 'Edit colour or size of Testline Bag Test Runner' }).click();
  const edit = page.getByRole('dialog', { name: 'Change colour or size' });
  await edit.getByRole('button', { name: 'Night Black' }).click();
  await edit.getByRole('radio', { name: /^11/ }).check({ force: true });
  await expectAccessible(page);
  await edit.getByRole('button', { name: 'Save changes' }).click();
  await expect(edit).toBeHidden();
  await expect(page.getByText('Night Black · Size 11')).toBeVisible();
  await expect(summary).toContainText('You save');
  await expect(summary).toContainText('$210.00');

  // A second item, then save it for later.
  await page.goto(TEST_PRODUCT);
  await page.getByRole('radio', { name: /^11/ }).check({ force: true });
  await page.getByRole('button', { name: 'Add to bag' }).click();
  await page.getByRole('dialog', { name: 'Added to your bag' }).getByRole('link', { name: /View bag/ }).click();
  const white = page.getByRole('main').getByRole('listitem').filter({ hasText: 'Cloud White · Size 11' });
  await white.getByRole('button', { name: 'Save for later' }).click();
  await expect(page.getByRole('heading', { name: 'Saved for later (1)' })).toBeVisible();
  await shoot(page, 'bag');

  // Signing in combines this guest bag into the account's bag.
  const email = `e2e-bag-${Date.now()}@blockandsole.test`;
  await registerAndConfirm(page, email);
  await page.goto('/sign-in');
  await page.getByLabel('Email').fill(email);
  await page.getByRole('textbox', { name: 'Password', exact: true }).fill(PASSWORD);
  await page.getByRole('button', { name: 'Sign in' }).click();
  await expect(page.getByRole('link', { name: 'Bag, 2 items' })).toBeVisible();
  await page.goto('/bag');
  await expect(page.getByText('Night Black · Size 11')).toBeVisible();
  await expect(page.getByRole('heading', { name: 'Saved for later (1)' })).toBeVisible();
  expect(errors).toEqual([]);
});

test('the bag explains a price drop since the item was added', async ({ page }) => {
  const errors = collectErrors(page);
  await page.goto(TEST_PRODUCT);
  await page.getByRole('radio', { name: /^11/ }).check({ force: true });
  await page.getByRole('button', { name: 'Add to bag' }).click();
  await expect(page.getByRole('dialog', { name: 'Added to your bag' })).toBeVisible();

  sql("UPDATE colourway SET sale_price = 119.99 WHERE style_code = 'E2E-BAG-WHT'");
  try {
    await page.goto('/bag');
    await expect(page.getByText('Price dropped from $140.00 to $119.99 since you added it.')).toBeVisible();
    await shoot(page, 'bag-price-change');
  } finally {
    sql("UPDATE colourway SET sale_price = NULL WHERE style_code = 'E2E-BAG-WHT'");
  }
  expect(errors).toEqual([]);
});

test('an empty bag points back to the shop', async ({ page }) => {
  await page.goto('/bag');
  await expect(page.getByRole('heading', { name: 'Your bag is empty' })).toBeVisible();
  await shoot(page, 'bag-empty');
});
