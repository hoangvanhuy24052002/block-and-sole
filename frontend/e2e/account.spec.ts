import AxeBuilder from '@axe-core/playwright';
import { expect, test, type Page } from '@playwright/test';

/**
 * Phase 3a account pages against the running stack, with emails read from Mailpit
 * (MAILPIT_URL, default http://localhost:8025). Screenshots go to docs/screenshots.
 */
const SHOTS = '../docs/screenshots';
const MAILPIT = process.env.MAILPIT_URL ?? 'http://localhost:8025';
const PASSWORD = 'Quiet-river-stone-42';
const WIDTHS = [
  { label: '1440', width: 1440, height: 900 },
  { label: '360', width: 360, height: 780 },
];

async function settle(page: Page) {
  await page.waitForLoadState('networkidle');
  await expect(page.locator('[aria-busy="true"]')).toHaveCount(0);
  await page.evaluate(() => document.fonts.ready);
}

async function expectAccessible(page: Page) {
  const results = await new AxeBuilder({ page }).withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22aa']).analyze();
  const summary = results.violations.map((v) => `${v.id} (${v.impact}): ${v.nodes.map((n) => n.target.join(' ')).join(', ')}`);
  expect(summary).toEqual([]);
}

async function shoot(page: Page, name: string) {
  for (const { label, width, height } of WIDTHS) {
    await page.setViewportSize({ width, height });
    await settle(page);
    await page.screenshot({ path: `${SHOTS}/${name}-${label}.png`, fullPage: true });
    await expectAccessible(page);
  }
  await page.setViewportSize({ width: 1440, height: 900 });
}

/** Waits for an email to `to` whose subject contains `subject` and returns the link with a token. */
async function linkFromEmail(page: Page, to: string, subject: string): Promise<string> {
  let link: string | undefined;
  await expect
    .poll(
      async () => {
        const search = await page.request.get(`${MAILPIT}/api/v1/search`, { params: { query: `to:"${to}" subject:"${subject}"` } });
        const found = (await search.json()) as { messages: Array<{ ID: string }> };
        const id = found.messages[0]?.ID;
        if (!id) return false;
        const message = (await (await page.request.get(`${MAILPIT}/api/v1/message/${id}`)).json()) as { Text: string };
        link = /https?:\/\/\S+#token=[A-Za-z0-9_-]+/.exec(message.Text)?.[0];
        return Boolean(link);
      },
      { timeout: 30_000, intervals: [1000] },
    )
    .toBe(true);
  // Emails link to APP_PUBLIC_URL; open the same path on the site under test.
  const url = new URL(link!);
  return url.pathname + url.hash;
}

for (const { name, path, heading } of [
  { name: 'sign-in', path: '/sign-in', heading: 'Sign in' },
  { name: 'register', path: '/register', heading: 'Create an account' },
  { name: 'forgot-password', path: '/forgot-password', heading: 'Reset your password' },
]) {
  test(`${name} page`, async ({ page }) => {
    await page.goto(path);
    await expect(page.getByRole('heading', { level: 1, name: heading })).toBeVisible();
    await shoot(page, name);
  });
}

test('register, confirm email, sign in, manage profile, addresses and password, sign out', async ({ page }) => {
  const email = `e2e-${Date.now()}@blockandsole.test`;
  const errors: string[] = [];
  page.on('console', (m) => {
    if (m.type() === 'error') errors.push(m.text());
  });

  // Register
  await page.goto('/register');
  await page.getByLabel('First name').fill('Avery');
  await page.getByLabel('Last name').fill('Stone');
  await page.getByLabel('Email').fill(email);
  await page.getByRole('textbox', { name: 'Password', exact: true }).fill(PASSWORD);
  await page.getByRole('button', { name: 'Create account' }).click();
  await expect(page.getByRole('main').getByRole('status')).toContainText('Check your inbox');

  // Confirm the email from the link in Mailpit
  await page.goto(await linkFromEmail(page, email, 'Confirm your email'));
  await expect(page.getByRole('heading', { level: 1, name: 'Email confirmed' })).toBeVisible();
  expect(page.url()).not.toContain('token=');

  // Sign in
  await page.getByRole('link', { name: 'Sign in' }).first().click();
  await page.getByLabel('Email').fill(email);
  await page.getByRole('textbox', { name: 'Password', exact: true }).fill(PASSWORD);
  await page.getByRole('button', { name: 'Sign in' }).click();
  await expect(page.getByRole('heading', { level: 1, name: 'Profile' })).toBeVisible();
  await expect(page.getByText('Confirmed', { exact: true })).toBeVisible();
  await shoot(page, 'account-profile');

  // Profile
  await page.getByLabel('Phone (optional)').fill('416 555 0100');
  await page.getByRole('button', { name: 'Save changes' }).click();
  await expect(page.getByText('Profile saved.')).toBeVisible();

  // Addresses
  await page.getByRole('navigation', { name: 'Account sections' }).getByRole('link', { name: 'Addresses' }).click();
  await expect(page.getByText('No saved addresses yet')).toBeVisible();
  await page.getByRole('button', { name: 'Add address' }).click();
  const dialog = page.getByRole('dialog', { name: 'Add an address' });
  await dialog.getByLabel('First name').fill('Avery');
  await dialog.getByLabel('Last name').fill('Stone');
  await dialog.getByLabel('Street address').fill('100 Queen St W');
  await dialog.getByLabel('City').fill('Toronto');
  await dialog.getByLabel('Province or territory').selectOption('ON');
  await dialog.getByLabel('Postal code').fill('d5h2n2');
  await dialog.getByRole('button', { name: 'Save address' }).click();
  await expect(dialog.getByText('Enter a Canadian postal code, like A1A 1A1.')).toBeVisible();
  await page.screenshot({ path: `${SHOTS}/account-address-dialog-1440.png` });
  await expectAccessible(page);
  await dialog.getByLabel('Postal code').fill('m5h2n2');
  await dialog.getByRole('button', { name: 'Save address' }).click();
  await expect(dialog).toBeHidden();
  await expect(page.getByText('M5H 2N2')).toBeVisible();
  await expect(page.getByText('Default', { exact: true })).toBeVisible();
  await shoot(page, 'account-addresses');

  // Password
  await page.getByRole('navigation', { name: 'Account sections' }).getByRole('link', { name: 'Password' }).click();
  await expect(page.getByRole('heading', { level: 1, name: 'Password' })).toBeVisible();
  await shoot(page, 'account-password');

  // Sign out with the keyboard from the header menu
  await page.getByRole('button', { name: 'Account' }).focus();
  await page.keyboard.press('ArrowDown');
  await page.keyboard.press('End');
  await expect(page.getByRole('menuitem', { name: 'Sign out' })).toBeFocused();
  await page.keyboard.press('Enter');
  await expect(page.getByRole('link', { name: 'Sign in' }).first()).toBeVisible();
  await page.goto('/account');
  await expect(page.getByRole('heading', { level: 1, name: 'Sign in' })).toBeVisible();

  expect(errors).toEqual([]);
});

test('forgot password emails a link that sets a new password once', async ({ page }) => {
  const email = `e2e-reset-${Date.now()}@blockandsole.test`;
  await page.goto('/register');
  await page.getByLabel('First name').fill('Jordan');
  await page.getByLabel('Last name').fill('Lee');
  await page.getByLabel('Email').fill(email);
  await page.getByRole('textbox', { name: 'Password', exact: true }).fill(PASSWORD);
  await page.getByRole('button', { name: 'Create account' }).click();
  await expect(page.getByRole('main').getByRole('status')).toBeVisible();

  await page.goto('/forgot-password');
  await page.getByLabel('Email').fill(email);
  await page.getByRole('button', { name: 'Send reset link' }).click();
  await expect(page.getByRole('main').getByRole('status')).toContainText('Check your inbox');

  const link = await linkFromEmail(page, email, 'Reset your');
  await page.goto(link);
  await expect(page.getByRole('heading', { level: 1, name: 'Choose a new password' })).toBeVisible();
  await shoot(page, 'reset-password');
  await page.getByRole('textbox', { name: 'New password', exact: true }).fill('Brand-new-laces-7731');
  await page.getByRole('textbox', { name: 'Confirm new password', exact: true }).fill('Brand-new-laces-7731');
  await page.getByRole('button', { name: 'Save new password' }).click();
  await expect(page.getByRole('heading', { level: 1, name: 'Sign in' })).toBeVisible();

  // The same link does not work twice.
  await page.goto(link);
  await page.getByRole('textbox', { name: 'New password', exact: true }).fill('Another-new-pass-123');
  await page.getByRole('textbox', { name: 'Confirm new password', exact: true }).fill('Another-new-pass-123');
  await page.getByRole('button', { name: 'Save new password' }).click();
  await expect(page.getByRole('main').getByRole('alert')).toContainText('expired or was already used');
});
