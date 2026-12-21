import { expect, test, type Page } from '@playwright/test';
import { PASSWORD, expectAccessible, linkFromEmail, resetRateLimits, shoot, sql, totp } from './helpers';

test.beforeAll(resetRateLimits);

/**
 * Phase 3b against the running stack: staff two-step sign-in, changing the email address and the
 * wishlist page. Needs Docker Compose (the staff role is granted in the database for the test) and Mailpit.
 */

async function registerAndConfirm(page: Page, email: string, firstName = 'Avery') {
  await page.goto('/register');
  await page.getByLabel('First name').fill(firstName);
  await page.getByLabel('Last name').fill('Stone');
  await page.getByRole('textbox', { name: 'Email', exact: true }).fill(email);
  await page.getByRole('textbox', { name: 'Password', exact: true }).fill(PASSWORD);
  await page.getByRole('button', { name: 'Create account' }).click();
  await expect(page.getByRole('main').getByRole('status')).toContainText('Check your inbox');
  await page.goto(await linkFromEmail(page, email, 'Confirm your email'));
  await expect(page.getByRole('heading', { level: 1, name: 'Email confirmed' })).toBeVisible();
}

async function signIn(page: Page, email: string) {
  await page.goto('/sign-in');
  await page.getByRole('textbox', { name: 'Email', exact: true }).fill(email);
  await page.getByRole('textbox', { name: 'Password', exact: true }).fill(PASSWORD);
  await page.getByRole('button', { name: 'Sign in' }).click();
}

async function signOut(page: Page) {
  await page.getByRole('button', { name: /Account/ }).click();
  await page.getByRole('menuitem', { name: 'Sign out' }).click();
  await expect(page.getByRole('link', { name: 'Sign in' }).first()).toBeVisible();
}

test('staff set up an authenticator, save recovery codes and need a code at every sign-in', async ({ page }) => {
  test.setTimeout(90_000); // a long journey with screenshots and accessibility checks at two widths
  const email = `e2e-staff-${Date.now()}@blockandsole.test`;
  const errors: string[] = [];
  page.on('console', (m) => {
    if (m.type() === 'error') errors.push(m.text());
  });
  await registerAndConfirm(page, email, 'Sam');
  sql(`DELETE FROM user_role WHERE user_id = (SELECT id FROM app_user WHERE email = '${email}');
       INSERT INTO user_role (user_id, role_code) SELECT id, 'STAFF' FROM app_user WHERE email = '${email}';`);

  // First sign-in: set-up is required before the account pages open. The first request after sign-in is a
  // POST, so this also checks that sign-in hands out the new CSRF token straight away.
  // (MockMvc cannot see that cookie, so this browser test is where it is covered.)
  await signIn(page, email);
  await expect(page.getByRole('heading', { level: 1, name: 'Set up two-step sign-in' })).toBeVisible();
  await shoot(page, 'two-step-setup');
  await page.getByRole('button', { name: 'Show QR code' }).click();
  await expect(page.getByRole('img', { name: 'QR code for your authenticator app' })).toBeVisible();
  const key = (await page.getByTestId('mfa-key').textContent()) ?? '';
  await shoot(page, 'two-step-qr');
  await page.getByLabel('6-digit code').fill(totp(key));
  await page.getByRole('button', { name: 'Turn on two-step sign-in' }).click();
  await expect(page.getByRole('heading', { name: 'Save your recovery codes' })).toBeVisible();
  const codes = await page.getByTestId('recovery-codes').locator('li').allTextContents();
  expect(codes).toHaveLength(10);
  await shoot(page, 'two-step-recovery-codes');
  await page.getByLabel('I saved my recovery codes').check();
  await page.getByRole('button', { name: 'Continue' }).click();
  await expect(page.getByRole('heading', { level: 1, name: 'Profile' })).toBeVisible();

  // Security page shows the two-step section to staff.
  await page.getByRole('navigation', { name: 'Account sections' }).getByRole('link', { name: 'Security' }).click();
  await expect(page.getByRole('heading', { level: 2, name: 'Two-step sign-in' })).toBeVisible();
  await expect(page.getByText('10 recovery codes left.')).toBeVisible();
  await shoot(page, 'account-security-staff');

  // Next sign-in asks for a code; a recovery code also works, once.
  await signOut(page);
  await signIn(page, email);
  await expect(page.getByRole('heading', { level: 1, name: 'Enter your code' })).toBeVisible();
  await shoot(page, 'two-step-code');
  await page.getByLabel('6-digit code').fill('000000');
  await page.getByRole('button', { name: 'Continue' }).click();
  await expect(page.getByText('That code didn’t work. Enter the newest code from your app.')).toBeVisible();
  await page.getByLabel('6-digit code').fill(totp(key, 1));
  await page.getByRole('button', { name: 'Continue' }).click();
  await expect(page.getByRole('heading', { level: 1, name: 'Profile' })).toBeVisible();

  await signOut(page);
  await signIn(page, email);
  await page.getByRole('button', { name: 'Use a recovery code instead' }).click();
  await page.getByLabel('Recovery code').fill(codes[0] ?? '');
  await page.getByRole('button', { name: 'Continue' }).click();
  await expect(page.getByRole('heading', { level: 1, name: 'Profile' })).toBeVisible();
  await page.goto('/account/security');
  await expect(page.getByText('9 recovery codes left.')).toBeVisible();

  // The deliberately wrong code answers 400, which the browser logs; nothing else may fail.
  expect(errors.filter((e) => !e.includes('status of 400'))).toEqual([]);
  expect(errors).toHaveLength(1);
});

test('changing the email needs the password and a link sent to the new address', async ({ page }) => {
  const stamp = Date.now();
  const email = `e2e-move-${stamp}@blockandsole.test`;
  const newEmail = `e2e-moved-${stamp}@blockandsole.test`;
  await registerAndConfirm(page, email);
  await signIn(page, email);
  await expect(page.getByRole('heading', { level: 1, name: 'Profile' })).toBeVisible();

  await page.getByRole('button', { name: 'Change email' }).click();
  const dialog = page.getByRole('dialog', { name: 'Change your email' });
  await dialog.getByLabel('New email address').fill(newEmail);
  await dialog.getByRole('textbox', { name: 'Current password', exact: true }).fill('Not-my-password-123');
  await dialog.getByRole('button', { name: 'Send confirmation link' }).click();
  await expect(dialog.getByText('Your current password is incorrect.')).toBeVisible();
  await page.screenshot({ path: '../docs/screenshots/account-email-dialog-1440.png' });
  await expectAccessible(page);
  await dialog.getByRole('textbox', { name: 'Current password', exact: true }).fill(PASSWORD);
  await dialog.getByRole('button', { name: 'Send confirmation link' }).click();
  await expect(dialog.getByRole('status')).toContainText(newEmail);
  await dialog.getByRole('button', { name: 'Done' }).click();
  // Nothing changes until the link is opened.
  await expect(page.getByText(email, { exact: true })).toBeVisible();

  await page.goto(await linkFromEmail(page, newEmail, 'Confirm your new email'));
  await expect(page.getByRole('heading', { level: 1, name: 'Email changed' })).toBeVisible();
  expect(page.url()).not.toContain('token=');
  await shoot(page, 'confirm-email');
  await page.getByRole('link', { name: 'Go to my account' }).click();
  await expect(page.getByText(newEmail, { exact: true })).toBeVisible();

  await signOut(page);
  await signIn(page, newEmail);
  await expect(page.getByRole('heading', { level: 1, name: 'Profile' })).toBeVisible();
});

test('wishlist page', async ({ page }) => {
  const email = `e2e-wish-${Date.now()}@blockandsole.test`;
  await registerAndConfirm(page, email);
  await signIn(page, email);
  await page.getByRole('navigation', { name: 'Account sections' }).getByRole('link', { name: 'Wishlist' }).click();
  // Products stay drafts until their images exist (docs/PROGRESS.md), so the list starts empty.
  await expect(page.getByRole('heading', { name: 'Nothing saved yet' })).toBeVisible();
  await shoot(page, 'account-wishlist');
});
