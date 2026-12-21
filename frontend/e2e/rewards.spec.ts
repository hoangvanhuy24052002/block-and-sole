import { expect, test, type Page } from '@playwright/test';
import { createAdmin, signInWithNewTwoStep } from './admin-helpers';
import {
  linkFromEmail, liveTestProduct, PASSWORD, resetRateLimits, retireTestProduct, shoot, sqlRows, TEST_PRODUCT,
} from './helpers';

test.beforeEach(resetRateLimits);

/**
 * Phase 12 against the running stack: a new customer gets the welcome bonus when they confirm their email, an
 * administrator adds points with a reason, and the customer chooses points in the bag and reads their
 * rewards page. Paying with points is covered by the backend tests (Stripe test keys are not set here).
 */

async function shootClean(page: Page, name: string) {
  const close = page.getByRole('button', { name: 'Dismiss notification' });
  while (await close.count() > 0) await close.first().click();
  await shoot(page, name);
}

test('a member collects points, an administrator adds some, and points come off in the bag', async ({ page, browser }) => {
  test.setTimeout(240_000);
  const stamp = Date.now();
  const email = `e2e-member-${stamp}@blockandsole.test`;
  const adminEmail = `e2e-rewards-admin-${stamp}@blockandsole.test`;
  const errors: string[] = [];
  page.on('console', (m) => {
    if (m.type() === 'error') errors.push(m.text());
  });

  liveTestProduct();
  try {
    // Guests read the program and are invited to join.
    await page.goto('/rewards');
    await expect(page.getByRole('heading', { level: 1, name: 'Block & Sole Rewards' })).toBeVisible();
    await expect(page.getByRole('heading', { name: 'Elite Collector' })).toBeVisible();
    await expect(page.getByRole('link', { name: 'Create an account' })).toBeVisible();
    await shootClean(page, 'rewards-program');

    // Registering and confirming the email gives the welcome bonus.
    await page.goto('/register');
    await page.getByLabel('First name').fill('Robin');
    await page.getByLabel('Last name').fill('Member');
    await page.getByRole('textbox', { name: 'Email', exact: true }).fill(email);
    await page.getByRole('textbox', { name: 'Password', exact: true }).fill(PASSWORD);
    await page.getByRole('button', { name: 'Create account' }).click();
    await expect(page.getByRole('main').getByRole('status')).toContainText('Check your inbox');
    await page.goto(await linkFromEmail(page, email, 'Confirm your email'));
    await expect(page.getByRole('heading', { level: 1, name: 'Email confirmed' })).toBeVisible();
    expect(sqlRows(`SELECT a.balance FROM loyalty_account a JOIN app_user u ON u.id = a.user_id WHERE u.email = '${email}'`)).toEqual(['500']);

    // An administrator adds 2,000 points with a reason the customer will read.
    const staffContext = await browser.newContext({ baseURL: test.info().project.use.baseURL });
    const admin = await staffContext.newPage();
    await createAdmin(admin, adminEmail);
    await signInWithNewTwoStep(admin, adminEmail);
    await admin.getByRole('navigation', { name: 'Admin' }).getByRole('link', { name: 'Customers', exact: true }).click();
    await admin.getByLabel('Search by name or email').fill(email);
    await admin.getByRole('button', { name: 'Search', exact: true }).click();
    await expect(admin).toHaveURL(/q=/);
    await expect(admin.getByRole('link', { name: 'Robin Member' })).toHaveCount(1);
    await admin.getByRole('link', { name: 'Robin Member' }).click();
    await expect(admin.getByRole('heading', { level: 2, name: 'Rewards' })).toBeVisible();
    await admin.getByRole('button', { name: 'Adjust points' }).click();
    const dialog = admin.getByRole('dialog');
    await dialog.getByRole('button', { name: 'Save adjustment' }).click();
    await expect(dialog.getByText('Give a reason.')).toBeVisible();
    await dialog.getByLabel(/^Points/).fill('2000');
    await dialog.getByLabel(/^Reason/).fill('Thanks for helping us test');
    await dialog.getByRole('button', { name: 'Save adjustment' }).click();
    await expect(admin.getByText('Points adjusted.')).toBeVisible();
    await expect(admin.getByText('Thanks for helping us test')).toBeVisible();
    await shootClean(admin, 'admin-customer-rewards');
    await staffContext.close();

    // The customer puts a $140 pair in the bag and uses 2,000 points: $10 off before tax.
    await page.goto('/sign-in');
    await page.getByRole('textbox', { name: 'Email', exact: true }).fill(email);
    await page.getByRole('textbox', { name: 'Password', exact: true }).fill(PASSWORD);
    await page.getByRole('button', { name: 'Sign in' }).click();
    await expect(page.getByRole('heading', { level: 1, name: 'Profile' })).toBeVisible();
    await page.goto(TEST_PRODUCT);
    await page.getByRole('radio', { name: /^11/ }).check({ force: true });
    await page.getByRole('button', { name: 'Add to bag' }).click();
    await page.goto('/bag');
    await expect(page.getByText('You have 2,500 points.')).toBeVisible();
    await page.getByRole('combobox', { name: /Points to use/ }).selectOption({ label: '2,000 points (−$10.00)' });
    await expect(page.getByText('Rewards (2,000 points)')).toBeVisible();
    await expect(page.getByText('$130.00')).toBeVisible();
    await shootClean(page, 'bag-rewards');

    // The rewards page: level, points, progress and history with the reason.
    await page.getByRole('link', { name: 'See details' }).click();
    await expect(page.getByRole('heading', { level: 1, name: 'My rewards' })).toBeVisible();
    await expect(page.getByText('2,500', { exact: true })).toBeVisible();
    await expect(page.getByRole('progressbar', { name: 'Spend toward the top level' })).toBeVisible();
    await expect(page.getByText('Adjustment by our team')).toBeVisible();
    await expect(page.getByText('Thanks for helping us test')).toBeVisible();
    await expect(page.getByText('Welcome bonus')).toBeVisible();
    await shootClean(page, 'account-rewards');

    // The homepage invitation sends members to their points.
    await page.goto('/');
    await expect(page.getByRole('link', { name: 'See my points' })).toHaveAttribute('href', '/account/rewards');
    expect(errors).toEqual([]);
  } finally {
    retireTestProduct();
  }
});
