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
  // Phase 5a: a promo code for the bag summary check.
  sql(`INSERT INTO coupon (code, description, type, value) VALUES ('E2E-TEN', '10% off for browser tests', 'PERCENT', 10)
       ON CONFLICT (code) DO UPDATE SET active = TRUE, times_used = 0`);
  // Phase 6: start the review check from an empty list.
  sql("DELETE FROM product_review WHERE product_id = (SELECT id FROM product WHERE slug = 'e2e-bag-runner')");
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
  await page.getByRole('textbox', { name: 'Email', exact: true }).fill(email);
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
  await page.getByRole('textbox', { name: 'Email', exact: true }).fill(email);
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

test('a guest applies a promo code and estimates tax for Ontario', async ({ page }) => {
  test.setTimeout(60_000);
  const errors: string[] = [];
  page.on('console', (m) => {
    if (m.type() === 'error' && !m.text().includes('422')) errors.push(m.text());
  });
  await page.goto(TEST_PRODUCT);
  await page.getByRole('radio', { name: /^11/ }).check({ force: true });
  await page.getByRole('button', { name: 'Add to bag' }).click();
  await page.getByRole('dialog', { name: 'Added to your bag' }).getByRole('link', { name: /View bag/ }).click();

  const summary = page.getByRole('complementary', { name: 'Summary' });
  await expect(summary).toContainText('Total before tax');
  await expect(summary).toContainText('$140.00');

  // A wrong code is refused with the reason; the right one shows its discount.
  const code = summary.getByRole('textbox', { name: 'Promo code' });
  await code.fill('NOT-A-CODE');
  await summary.getByRole('button', { name: 'Apply' }).click();
  await expect(summary.getByText('This code isn’t valid.').or(summary.getByText("This code isn't valid."))).toBeVisible();
  await code.fill('e2e-ten');
  await summary.getByRole('button', { name: 'Apply' }).click();
  await expect(summary.getByText('Promo code E2E-TEN')).toBeVisible();
  await expect(summary).toContainText('−$14.00');
  await expect(summary).toContainText('Free');

  // $140 - $14 = $126, free delivery, HST 13% = $16.38, total $142.38.
  await summary.getByRole('combobox', { name: /Estimate tax for/ }).selectOption('ON');
  await expect(summary.getByText('HST (13%)')).toBeVisible();
  await expect(summary).toContainText('$16.38');
  await expect(summary).toContainText('$142.38');
  await shoot(page, 'bag-promo-estimate');

  await summary.getByRole('button', { name: 'Remove promo code E2E-TEN' }).click();
  await expect(summary.getByRole('textbox', { name: 'Promo code' })).toBeVisible();
  await expect(summary).toContainText('$158.20'); // 140 + 13% HST
  expect(errors).toEqual([]);
});

test('"Buy now" goes straight to checkout, which prices delivery and tax on the server', async ({ page }) => {
  test.setTimeout(60_000);
  const errors = collectErrors(page);
  await page.goto(TEST_PRODUCT);
  await page.getByRole('radio', { name: /^11/ }).check({ force: true });
  await page.getByRole('button', { name: 'Buy now' }).click();
  await expect(page).toHaveURL(/\/checkout$/);
  await expect(page.getByRole('heading', { level: 1, name: 'Checkout' })).toBeVisible();

  const summary = page.getByRole('complementary', { name: 'Summary' });
  await expect(summary).toContainText('Test Runner');
  await page.getByRole('combobox', { name: /Province/ }).selectOption('BC');
  await page.getByRole('textbox', { name: /Postal code/ }).fill('V6B 1A1');
  // $140, free delivery over $99, GST 5% + BC PST 7% = $16.80.
  await expect(summary.getByText('GST (5%)')).toBeVisible();
  await expect(summary.getByText('PST (7%)')).toBeVisible();
  await expect(summary).toContainText('$156.80');

  // Pickup is priced at the store's province.
  await page.getByRole('radio', { name: /Pick up in store/ }).check();
  await expect(page.getByRole('combobox', { name: /Store/ })).toBeVisible();

  // Without Stripe keys in .env the page says payment is unavailable; with keys, the Payment Element appears.
  const paymentsReady = await page.evaluate(async () =>
    (await (await fetch('/api/v1/checkout/options')).json() as { paymentsAvailable: boolean }).paymentsAvailable);
  const proceed = page.getByRole('button', { name: 'Continue to payment' });
  if (paymentsReady) {
    await expect(proceed).toBeEnabled();
  } else {
    await expect(page.getByRole('alert').filter({ hasText: 'Online payment isn’t available' })).toBeVisible();
    await expect(proceed).toBeDisabled();
  }
  await page.getByRole('radio', { name: /Standard shipping/ }).check();
  await shoot(page, 'checkout');
  await expectAccessible(page);
  expect(errors).toEqual([]);
});

test('a signed-in customer reviews a shoe and others can see it (Phase 6)', async ({ page }) => {
  test.setTimeout(90_000);
  const errors = collectErrors(page);
  const email = `e2e-review-${Date.now()}@example.com`;
  await registerAndConfirm(page, email);
  await page.goto('/sign-in');
  await page.getByRole('textbox', { name: 'Email', exact: true }).fill(email);
  await page.getByRole('textbox', { name: 'Password', exact: true }).fill(PASSWORD);
  await page.getByRole('button', { name: 'Sign in' }).click();
  await expect(page).toHaveURL(/\/account/);
  await page.goto(`${TEST_PRODUCT}#reviews`);
  const reviews = page.locator('#reviews');
  await expect(reviews.getByText('No reviews yet.', { exact: false })).toBeVisible();
  await reviews.getByRole('button', { name: 'Write a review' }).click();

  const dialog = page.getByRole('dialog', { name: 'Write a review' });
  await dialog.getByRole('button', { name: 'Post review' }).click();
  await expect(dialog.getByText('Choose a rating from 1 to 5 stars.')).toBeVisible();
  await dialog.getByText('4★').click();
  await dialog.getByLabel('Headline').fill('Light and steady');
  await dialog.getByLabel('Your review').fill('Comfortable on long walks; the heel holds well.');
  await dialog.getByLabel('How did they fit?').selectOption('TRUE');
  await expectAccessible(page);
  await dialog.getByRole('button', { name: 'Post review' }).click();
  await expect(dialog).toBeHidden();

  await expect(reviews.getByRole('heading', { name: 'Light and steady' })).toBeVisible();
  await expect(reviews.getByText('Robin H.', { exact: true })).toBeVisible();
  await expect(reviews.getByText('You reviewed this shoe.')).toBeVisible();
  await expect(reviews.getByText('Verified purchase')).toHaveCount(0); // no delivered order for this shoe
  await reviews.scrollIntoViewIfNeeded();
  await shoot(page, 'phase6-reviews');

  await page.goto('/account/reviews');
  await expect(page.getByRole('heading', { level: 1, name: 'My reviews' })).toBeVisible();
  await expect(page.getByText('Light and steady')).toBeVisible();
  await expect(page.getByText('Published')).toBeVisible();
  expect(errors).toEqual([]);
});

test('the product page in French: prices, breadcrumbs and filters in French (Phase 16a)', async ({ page }) => {
  await page.goto(`/fr${TEST_PRODUCT}`);
  await expect(page.locator('html')).toHaveAttribute('lang', 'fr-CA');
  await expect(page.getByRole('heading', { level: 1, name: 'Bag Test Runner' })).toBeVisible();
  // French money: "140,00 $" (a comma for cents, the sign after; the space is a no-break space).
  await expect(page.getByText(/^140,00\s\$$/).first()).toBeVisible();
  await expect(page.getByRole('link', { name: 'Accueil' }).first()).toBeVisible();
  await shoot(page, 'fr-product');

  await page.goto('/fr/men');
  await expect(page.getByText('Bag Test Runner').first()).toBeVisible();
  // The size filter group is named in French (it may start collapsed).
  await expect(page.getByText(/Pointure hommes \(US\)/).first()).toBeAttached();
});
