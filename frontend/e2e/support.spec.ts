import { expect, test, type Page } from '@playwright/test';
import { createAdmin, signInWithNewTwoStep } from './admin-helpers';
import { linkFromEmail, PASSWORD, resetRateLimits, shoot, solidPng, sql, sqlRows } from './helpers';

test.beforeEach(resetRateLimits);

/**
 * Phase 14 against the running stack: the store locator with no map key, a customer's support ticket answered by
 * staff (with an internal note the customer never sees, and the reply email in Mailpit), the in-app notification
 * bell, and a guest who follows their ticket through the private link in the email.
 */

const MAILPIT = process.env.MAILPIT_URL ?? 'http://localhost:8025';

async function shootClean(page: Page, name: string) {
  const close = page.getByRole('button', { name: 'Dismiss notification' });
  while (await close.count() > 0) await close.first().click();
  await shoot(page, name);
}

/** The text of the newest email to `to` whose subject contains `subject`. */
async function emailText(page: Page, to: string, subject: string): Promise<string> {
  let text = '';
  await expect.poll(async () => {
    const search = await page.request.get(`${MAILPIT}/api/v1/search`, { params: { query: `to:"${to}" subject:"${subject}"` } });
    const id = ((await search.json()) as { messages: Array<{ ID: string }> }).messages[0]?.ID;
    if (!id) return false;
    text = ((await (await page.request.get(`${MAILPIT}/api/v1/message/${id}`)).json()) as { Text: string }).Text;
    return true;
  }, { timeout: 30_000, intervals: [1000] }).toBe(true);
  return text;
}

test('store locator: search by city and postal code, store page with hours and directions', async ({ page }) => {
  await page.goto('/stores');
  await expect(page.getByRole('heading', { level: 1, name: 'Find a store' })).toBeVisible();
  await expect(page.getByRole('link', { name: 'Queen Street West' })).toBeVisible();
  await expect(page.getByRole('link', { name: 'Granville Street' })).toBeVisible();
  await shootClean(page, 'stores');

  await page.getByRole('textbox', { name: 'City or postal code' }).fill('vancouver');
  await page.getByRole('button', { name: 'Search', exact: true }).click();
  await expect(page.getByText('1 store matching "vancouver"')).toBeVisible();
  await expect(page.getByRole('link', { name: 'Queen Street West' })).toHaveCount(0);

  // A postal code with no store in its area falls back to the province (first letter).
  await page.getByRole('textbox', { name: 'City or postal code' }).fill('M4C 1B5');
  await page.getByRole('button', { name: 'Search', exact: true }).click();
  await expect(page.getByText(/in the same province/)).toBeVisible();
  await expect(page.getByRole('link', { name: 'Queen Street West' })).toBeVisible();

  await page.getByRole('link', { name: 'Queen Street West' }).click();
  await expect(page.getByRole('heading', { level: 1, name: 'Queen Street West' })).toBeVisible();
  await expect(page.getByRole('link', { name: /Directions/ })).toHaveAttribute('href', /google\.com\/maps\/dir\/\?api=1&destination=/);
  await expect(page.getByRole('row', { name: /Sunday/ })).toBeVisible();
  await shootClean(page, 'store-detail');

  // The header link reaches the locator on phones too.
  await page.setViewportSize({ width: 360, height: 780 });
  await page.goto('/');
  await page.getByRole('button', { name: /menu/i }).first().click();
  await page.getByRole('dialog', { name: 'Menu' }).getByRole('link', { name: 'Find a store' }).click();
  await expect(page).toHaveURL(/\/stores$/);
});

test('a customer opens a ticket; staff add a note and reply; the customer sees the reply and the bell', async ({ page, browser }) => {
  test.setTimeout(240_000);
  const stamp = Date.now();
  const email = `e2e-support-${stamp}@blockandsole.test`;
  const adminEmail = `e2e-support-admin-${stamp}@blockandsole.test`;
  const errors: string[] = [];
  page.on('console', (m) => {
    if (m.type() === 'error') errors.push(m.text());
  });

  await page.goto('/register');
  await page.getByLabel('First name').fill('Casey');
  await page.getByLabel('Last name').fill('Tester');
  await page.getByRole('textbox', { name: 'Email', exact: true }).fill(email);
  await page.getByRole('textbox', { name: 'Password', exact: true }).fill(PASSWORD);
  await page.getByRole('button', { name: 'Create account' }).click();
  await expect(page.getByRole('main').getByRole('status')).toContainText('Check your inbox');
  await page.goto(await linkFromEmail(page, email, 'Confirm your email'));
  await expect(page.getByRole('heading', { level: 1, name: 'Email confirmed' })).toBeVisible();
  await page.goto('/sign-in');
  await page.getByRole('textbox', { name: 'Email', exact: true }).fill(email);
  await page.getByRole('textbox', { name: 'Password', exact: true }).fill(PASSWORD);
  await page.getByRole('button', { name: 'Sign in' }).click();
  await expect(page.getByRole('heading', { level: 1, name: 'Profile' })).toBeVisible();

  // Open a ticket with a photo from the account.
  await page.getByRole('navigation', { name: 'Account sections' }).getByRole('link', { name: 'Support' }).click();
  await expect(page.getByRole('heading', { level: 1, name: 'Support tickets' })).toBeVisible();
  await page.getByRole('link', { name: 'New message' }).click();
  await page.getByRole('combobox', { name: /Topic/ }).selectOption({ label: 'Product and sizing' });
  await page.getByRole('textbox', { name: /Subject/ }).fill('Sizing for wide feet');
  await page.getByRole('textbox', { name: /Message/ }).fill('Do the runners come in a wide fit? Photo of my current pair attached.');
  await page.getByRole('combobox', { name: /Store/ }).selectOption({ label: 'Queen Street West, Toronto' });
  await page.locator('input[type=file]').setInputFiles({ name: 'pair.png', mimeType: 'image/png', buffer: solidPng(400, 300, [40, 90, 160]) });
  await expect(page.getByText('pair.png')).toBeVisible();
  await shootClean(page, 'account-support-new');
  await page.getByRole('button', { name: 'Send message' }).click();
  await expect(page.getByRole('heading', { level: 1, name: 'Sizing for wide feet' })).toBeVisible();
  const ticket = new URL(page.url()).pathname.split('/').pop() ?? '';
  expect(ticket).toMatch(/^SR-[0-9A-Z]{8}$/);
  await expect(page.getByRole('img', { name: 'Attached image 1' })).toBeVisible();
  expect(await emailText(page, email, `We've received your message ${ticket}`)).toContain(ticket);

  // Staff: find it in the inbox, add an internal note, reply and raise the priority.
  const staffContext = await browser.newContext({ baseURL: test.info().project.use.baseURL });
  const admin = await staffContext.newPage();
  await createAdmin(admin, adminEmail);
  await signInWithNewTwoStep(admin, adminEmail);
  await admin.getByRole('navigation', { name: 'Admin' }).getByRole('link', { name: 'Support inbox' }).click();
  await expect(admin.getByRole('heading', { level: 1, name: 'Support inbox' })).toBeVisible();
  await admin.getByLabel('Search number, subject, name or email').fill(ticket);
  await admin.getByRole('button', { name: 'Search', exact: true }).click();
  await expect(admin).toHaveURL(new RegExp(`q=${ticket}`));
  const row = admin.locator(`a[href="/admin/support/${ticket}"]`);
  await expect(row).toBeVisible();
  await expect(admin.getByRole('link', { name: 'Sizing for wide feet' })).toHaveCount(1);
  await shootClean(admin, 'admin-support-inbox');
  await row.click();
  await expect(admin.getByRole('heading', { level: 1, name: 'Sizing for wide feet' })).toBeVisible();
  await expect(admin.getByRole('img', { name: 'Attached image 1' })).toBeVisible();

  await admin.getByRole('checkbox', { name: /Internal note/ }).check();
  await admin.getByRole('textbox', { name: 'Note for the team' }).fill('Wide fit arrives in March; check with the buyer.');
  await admin.getByRole('button', { name: 'Save note' }).click();
  await expect(admin.getByText('Internal note saved')).toBeVisible();
  await expect(admin.getByRole('list', { name: 'Conversation' }).getByText('Wide fit arrives in March; check with the buyer.')).toBeVisible();

  await admin.getByRole('textbox', { name: /Message to/ }).fill('Thanks Casey. A wide fit of this runner arrives in March. Want us to let you know?');
  await admin.getByRole('button', { name: 'Send reply' }).click();
  await expect(admin.getByText('Reply sent to the customer')).toBeVisible();
  await expect(admin.getByRole('list', { name: 'Conversation' }).getByText(/A wide fit of this runner arrives in March/)).toBeVisible();
  await admin.getByRole('combobox', { name: 'Priority' }).selectOption({ label: 'High' });
  await admin.getByRole('button', { name: 'Save changes' }).click();
  await expect(admin.getByText(/changed priority from Low to High/)).toBeVisible();
  await expect(admin.getByRole('combobox', { name: 'Status' })).toHaveValue('WAITING_ON_CUSTOMER');
  await shootClean(admin, 'admin-support-ticket');
  await staffContext.close();

  // The reply is emailed and listed under the bell; the internal note is never shown to the customer.
  const reply = await emailText(page, email, `New reply on your ticket ${ticket}`);
  expect(reply).toContain('A wide fit of this runner arrives in March');
  expect(reply).not.toContain('check with the buyer');
  await page.goto('/account');
  await expect(page.getByRole('link', { name: /Notifications, [1-9]\d* unread/ })).toBeVisible();
  await page.getByRole('link', { name: /Notifications, [1-9]\d* unread/ }).click();
  await expect(page.getByRole('heading', { level: 1, name: 'Notifications' })).toBeVisible();
  await expect(page.getByText(`New reply on ${ticket}`)).toBeVisible();
  await shootClean(page, 'account-notifications');
  await page.getByRole('button', { name: 'View ticket' }).first().click();
  await expect(page.getByRole('heading', { level: 1, name: 'Sizing for wide feet' })).toBeVisible();
  await expect(page.getByText('Waiting for your reply')).toBeVisible();
  await expect(page.getByText('check with the buyer')).toHaveCount(0);
  await shootClean(page, 'account-support-ticket');

  await page.goto('/account/notifications/settings');
  await expect(page.getByRole('group', { name: 'Release reminders' }).getByRole('checkbox', { name: 'Email me' })).toBeVisible();
  await shootClean(page, 'account-notification-settings');

  // Another customer's ticket number is simply not found.
  const other = sqlRows(`SELECT ticket_number FROM support_ticket WHERE email <> '${email}' LIMIT 1`)[0];
  if (other) {
    await page.goto(`/account/support/${other}`);
    await expect(page.getByRole('heading', { name: 'Ticket not found' })).toBeVisible();
  }
  expect(errors.filter((e) => !e.includes('404'))).toEqual([]);
});

test('a guest uses the contact form and follows the ticket through the private email link', async ({ page }) => {
  const stamp = Date.now();
  const email = `e2e-guest-support-${stamp}@blockandsole.test`;
  await page.goto('/help/contact');
  await expect(page.getByRole('heading', { level: 1, name: 'Contact us' })).toBeVisible();
  await shootClean(page, 'contact');
  await page.getByRole('textbox', { name: /Your name/ }).fill('Morgan Guest');
  await page.getByRole('textbox', { name: /Email/ }).fill(email);
  await page.getByRole('combobox', { name: /Topic/ }).selectOption({ label: 'Shipping' });
  await page.getByRole('textbox', { name: /Subject/ }).fill('Do you ship to Yukon?');
  await page.getByRole('textbox', { name: /Message/ }).fill('Planning an order to Whitehorse.');
  await page.getByRole('button', { name: 'Send message' }).click();
  await expect(page.getByRole('heading', { name: /Message sent: SR-/ })).toBeVisible();
  await expect(page.getByText(`We have emailed ${email} a private link`)).toBeVisible();

  const link = await linkFromEmail(page, email, "We've received your message");
  expect(link).toMatch(/^\/help\/contact\/ticket#token=/);
  await page.goto(link);
  await expect(page.getByRole('heading', { level: 1, name: 'Do you ship to Yukon?' })).toBeVisible();
  // The token leaves the address bar once read.
  await expect(page).toHaveURL(/\/help\/contact\/ticket$/);
  await page.getByRole('textbox', { name: 'Your message' }).fill('Also: is there a duty charge?');
  await page.getByRole('button', { name: 'Send reply' }).click();
  await expect(page.getByText('Also: is there a duty charge?')).toBeVisible();
  await shootClean(page, 'guest-ticket');

  // Only the hash of the token is stored.
  const [stored] = sqlRows(`SELECT l.token_hash FROM support_link l JOIN support_ticket t ON t.id = l.ticket_id WHERE t.email = '${email}' LIMIT 1`);
  const token = link.split('#token=')[1] ?? '';
  expect(token.length).toBeGreaterThan(20);
  expect(stored).toMatch(/^[0-9a-f]{64}$/);
  expect(stored).not.toBe(token);
  sql(`UPDATE support_ticket SET status = 'CLOSED', closed_at = now() WHERE email = '${email}'`);
});

test('admin stores editor shows details, hours, holidays and photos', async ({ page }) => {
  const adminEmail = `e2e-stores-admin-${Date.now()}@blockandsole.test`;
  await createAdmin(page, adminEmail);
  await signInWithNewTwoStep(page, adminEmail);
  await page.getByRole('navigation', { name: 'Admin' }).getByRole('link', { name: 'Stores', exact: true }).click();
  await expect(page.getByRole('heading', { level: 1, name: 'Stores' })).toBeVisible();
  await page.getByRole('link', { name: 'Granville Street' }).click();
  await expect(page.getByRole('heading', { level: 2, name: 'Weekly hours' })).toBeVisible();
  await expect(page.getByLabel('Opens on Monday')).toHaveValue('10:00');
  await shootClean(page, 'admin-store-editor');
});
