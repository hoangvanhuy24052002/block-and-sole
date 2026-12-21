import { expect, test, type Page } from '@playwright/test';
import { PASSWORD, resetRateLimits, shoot, sqlRows } from './helpers';

test.beforeEach(resetRateLimits);

/**
 * Phase 16a against the running stack: the French shop under /fr (D110), the language switch saved on the account,
 * the data download (D114) and deleting the account (D113), with the goodbye email in Mailpit.
 */

const MAILPIT = process.env.MAILPIT_URL ?? 'http://localhost:8025';

async function shootClean(page: Page, name: string) {
  const close = page.getByRole('button', { name: /Dismiss notification|Fermer la notification/ });
  while (await close.count() > 0) await close.first().click();
  await shoot(page, name);
}

async function register(page: Page, email: string, path = '/register') {
  await page.goto(path);
  await page.getByLabel(/First name|Prénom/).fill('Camille');
  await page.getByLabel(/Last name|Nom de famille|^Nom$/).fill('Roy');
  await page.getByRole('textbox', { name: /^(Email|Courriel)$/ }).fill(email);
  await page.getByRole('textbox', { name: /^(Password|Mot de passe)$/ }).fill(PASSWORD);
  await page.getByRole('button', { name: /Create account|Créer un compte|Créer mon compte/ }).click();
  await expect(page.getByRole('main').getByRole('status')).toBeVisible();
}

async function signIn(page: Page, email: string) {
  await page.goto('/sign-in');
  await page.getByRole('textbox', { name: 'Email', exact: true }).fill(email);
  await page.getByRole('textbox', { name: 'Password', exact: true }).fill(PASSWORD);
  await page.getByRole('button', { name: 'Sign in' }).click();
  await expect(page.getByRole('heading', { level: 1, name: 'Profile' })).toBeVisible();
}

test('the French shop: home, sale, help, and the switch back to English', async ({ page }) => {
  await page.goto('/fr');
  await expect(page.locator('html')).toHaveAttribute('lang', 'fr-CA');
  await expect(page.getByRole('link', { name: /Nouveautés/ }).first()).toBeVisible();
  await shootClean(page, 'fr-home');

  // The switch goes to the same page in English and keeps the query.
  await page.goto('/fr/sale?sort=discount');
  const toEnglish = page.getByRole('link', { name: /English/ }).first();
  await expect(toEnglish).toHaveAttribute('href', '/sale?sort=discount');

  // The French product page is checked in bag.spec.ts, which owns the shared test product.

  await page.goto('/fr/help/faq');
  await expect(page.getByRole('heading', { level: 1, name: 'Foire aux questions' })).toBeVisible();
  await shootClean(page, 'fr-faq');

  await toEnglishFrom(page);
});

async function toEnglishFrom(page: Page) {
  await page.getByRole('link', { name: /English/ }).first().click();
  await expect(page).toHaveURL(/\/help\/faq$/);
  await expect(page.locator('html')).toHaveAttribute('lang', 'en-CA');
  await expect(page.getByRole('heading', { level: 1, name: /Frequently asked questions|FAQ/i })).toBeVisible();
}

test('a signed-in switch to French is saved on the account', async ({ page }) => {
  const email = `e2e-fr-${Date.now()}@blockandsole.test`;
  await register(page, email);
  await signIn(page, email);
  await page.getByRole('link', { name: /Français/ }).first().click();
  await expect(page).toHaveURL(/\/fr\/account$/);
  await expect(page.getByRole('heading', { level: 1, name: 'Profil' })).toBeVisible();
  expect(sqlRows(`SELECT locale FROM app_user WHERE email = '${email}'`)).toEqual(['fr']);
});

test('Account → Privacy: download my data, then delete the account', async ({ page }) => {
  const email = `e2e-privacy-${Date.now()}@blockandsole.test`;
  await register(page, email);
  await signIn(page, email);

  await page.getByRole('navigation', { name: 'Account' }).getByRole('link', { name: 'Privacy' }).click();
  await expect(page.getByRole('heading', { level: 1, name: 'Privacy' })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Delete my account' })).toBeVisible();
  await shootClean(page, 'account-privacy');

  // The download needs the password again and gives a JSON file of this account.
  const download = page.getByRole('region', { name: 'Download my data' });
  await download.getByLabel(/Your password/).fill(PASSWORD);
  const [file] = await Promise.all([
    page.waitForEvent('download'),
    download.getByRole('button', { name: 'Download my data' }).click(),
  ]);
  expect(file.suggestedFilename()).toMatch(/^block-and-sole-data-\d{4}-\d{2}-\d{2}\.json$/);
  const data = JSON.parse(await (await import('node:fs/promises')).readFile(await file.path(), 'utf8')) as {
    account: { email: string };
  };
  expect(data.account.email).toBe(email);

  // Deleting asks for the password and the word DELETE.
  const toasts = page.getByRole('button', { name: 'Dismiss notification' });
  while (await toasts.count() > 0) await toasts.first().click();
  await page.getByRole('button', { name: 'Delete my account' }).click();
  const dialog = page.getByRole('dialog', { name: 'Delete your account?' });
  await dialog.getByLabel(/Your password/).fill(PASSWORD);
  await dialog.getByLabel(/Type DELETE to confirm/).fill('DELETE');
  await shoot(page, 'account-delete-dialog');
  await dialog.getByRole('button', { name: 'Delete my account' }).click();

  await expect(page).toHaveURL(/\/$/);
  await expect(page.getByText('Your account was deleted.')).toBeVisible();
  expect(sqlRows(`SELECT count(*) FROM app_user WHERE email = '${email}'`)).toEqual(['0']);

  // The goodbye email went to the old address, and the old password no longer signs in.
  await expect.poll(async () => {
    const search = await page.request.get(`${MAILPIT}/api/v1/search`, { params: { query: `to:"${email}" subject:"deleted"` } });
    return ((await search.json()) as { messages: unknown[] }).messages.length;
  }, { timeout: 30_000, intervals: [1000] }).toBeGreaterThan(0);
  await page.goto('/sign-in');
  await page.getByRole('textbox', { name: 'Email', exact: true }).fill(email);
  await page.getByRole('textbox', { name: 'Password', exact: true }).fill(PASSWORD);
  await page.getByRole('button', { name: 'Sign in' }).click();
  await expect(page.getByText('The email or password is incorrect.')).toBeVisible();
});
