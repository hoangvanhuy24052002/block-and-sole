import { expect, type Page } from '@playwright/test';
import { PASSWORD, sql, totp } from './helpers';

/** Registers a verified account and makes it an administrator. */
export async function createAdmin(page: Page, email: string) {
  await page.goto('/register');
  await page.getByLabel('First name').fill('Dana');
  await page.getByLabel('Last name').fill('Admin');
  await page.getByRole('textbox', { name: 'Email', exact: true }).fill(email);
  await page.getByRole('textbox', { name: 'Password', exact: true }).fill(PASSWORD);
  await page.getByRole('button', { name: 'Create account' }).click();
  await expect(page.getByRole('main').getByRole('status')).toContainText('Check your inbox');
  sql(`UPDATE app_user SET email_verified_at = now() WHERE email = '${email}';
       DELETE FROM user_role WHERE user_id = (SELECT id FROM app_user WHERE email = '${email}');
       INSERT INTO user_role (user_id, role_code) SELECT id, 'ADMIN' FROM app_user WHERE email = '${email}';`);
}

/** Signs a new administrator in; the admin area sends them through two-step set-up first. */
export async function signInWithNewTwoStep(page: Page, email: string) {
  // The admin area sends a visitor to sign in, then to the two-step set-up, then back.
  await page.goto('/admin');
  await expect(page).toHaveURL(/\/sign-in\?next=%2Fadmin/);
  await page.getByRole('textbox', { name: 'Email', exact: true }).fill(email);
  await page.getByRole('textbox', { name: 'Password', exact: true }).fill(PASSWORD);
  await page.getByRole('button', { name: 'Sign in' }).click();
  await expect(page.getByRole('heading', { level: 1, name: 'Set up two-step sign-in' })).toBeVisible();
  await page.getByRole('button', { name: 'Show QR code' }).click();
  const key = (await page.getByTestId('mfa-key').textContent()) ?? '';
  await page.getByLabel('6-digit code').fill(totp(key));
  await page.getByRole('button', { name: 'Turn on two-step sign-in' }).click();
  await page.getByLabel('I saved my recovery codes').check();
  await page.getByRole('button', { name: 'Continue' }).click();
}
