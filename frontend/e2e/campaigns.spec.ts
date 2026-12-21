import { expect, test, type Page } from '@playwright/test';
import { createAdmin, signInWithNewTwoStep } from './admin-helpers';
import { linkFromEmail, resetRateLimits, shoot, sql, sqlRows } from './helpers';

/**
 * Phase 15 against the running stack: a guest signs up in the footer and confirms by email (double opt-in), an
 * administrator writes, previews, tests and sends a campaign, the guest clicks through the tracked link and leaves
 * through the unsubscribe page, and the results and consent history show it.
 *
 * Needs the API's campaign job to run often: start it with APP_JOBS_CAMPAIGN_INTERVAL=5s (see docs/setup.md).
 */

const MAILPIT = process.env.MAILPIT_URL ?? 'http://localhost:8025';
const ADDRESS = '418 Queen Street West, Toronto ON M5V 2A7';
let savedAddress = '';

test.beforeAll(() => {
  savedAddress = sqlRows("SELECT value FROM setting WHERE setting_key = 'store.address'")[0] ?? '';
  // Every marketing email needs the mailing address (D102); keep the owner's value if there is one.
  if (!savedAddress) sql(`UPDATE setting SET value = '${ADDRESS}' WHERE setting_key = 'store.address'`);
});
test.afterAll(() => {
  if (!savedAddress) sql("UPDATE setting SET value = '' WHERE setting_key = 'store.address'");
});
test.beforeEach(resetRateLimits);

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
  }, { timeout: 90_000, intervals: [2000] }).toBe(true);
  return text;
}

test('footer sign-up, campaign send, tracked click, unsubscribe and results', async ({ page }) => {
  test.setTimeout(240_000);
  const stamp = Date.now();
  const guest = `e2e-news-${stamp}@example.com`;
  const admin = `e2e-campaigns-${stamp}@example.com`;
  const subject = `Winter pairs ${stamp}`;

  // 1. A guest signs up in the footer and confirms from the email.
  await page.goto('/');
  const footer = page.getByRole('form', { name: 'Get our emails' });
  await footer.getByRole('textbox', { name: 'Your email for news and offers' }).fill(guest);
  await footer.getByRole('button', { name: 'Sign up' }).click();
  await expect(page.getByText('Check your inbox')).toBeVisible();
  expect(sqlRows(`SELECT count(*) FROM subscriber s JOIN subscriber_topic t ON t.subscriber_id = s.id
                  WHERE s.email = '${guest}' AND t.confirmed_at IS NULL`)).toEqual(['1']);
  await page.goto(await linkFromEmail(page, guest, 'Confirm your Block & Sole emails'));
  await expect(page.getByText("You're signed up.")).toBeVisible();
  await expect(page).toHaveURL(/\/newsletter\/confirm$/);
  await shootClean(page, 'newsletter-confirm');

  // 2. An administrator writes a campaign for people who never bought.
  await createAdmin(page, admin);
  await signInWithNewTwoStep(page, admin);
  await page.goto('/admin/campaigns');
  await expect(page.getByRole('heading', { level: 1, name: 'Email campaigns' })).toBeVisible();
  await page.getByRole('link', { name: 'New campaign' }).click();
  await page.getByRole('textbox', { name: 'Name', exact: true }).fill(`E2E winter ${stamp}`);
  await page.getByRole('textbox', { name: 'Subject', exact: true }).fill(subject);
  await page.getByRole('textbox', { name: 'Heading', exact: true }).fill('Fresh pairs for cold streets');
  await page.getByRole('textbox', { name: 'Text', exact: true }).fill('Warm linings, grippy soles.\n\nFind them in store this week.');
  await page.getByRole('button', { name: 'Button', exact: true }).click();
  await page.getByRole('textbox', { name: 'Button text', exact: true }).fill('Find a store');
  await page.getByRole('textbox', { name: 'Store page', exact: true }).fill('https://example.com/elsewhere');
  await page.getByRole('checkbox', { name: 'Never bought' }).check();
  await expect(page.getByText(/\d[\d,]* (people match|person matches)/).first()).toBeVisible();

  // A link off the store is refused with the reason on the field.
  await page.getByRole('button', { name: 'Save draft' }).click();
  await expect(page.getByText(/page on this store/i).first()).toBeVisible();
  await page.getByRole('textbox', { name: 'Store page', exact: true }).fill('/stores');
  await page.getByRole('button', { name: 'Save draft' }).click();
  await expect(page).toHaveURL(/\/admin\/campaigns\/\d+$/);
  await page.getByRole('button', { name: 'Update preview' }).click();
  await expect(page.frameLocator('iframe[title="Email preview"]').getByText('Fresh pairs for cold streets')).toBeVisible();
  await expect(page.frameLocator('iframe[title="Email preview"]').getByText(ADDRESS.split(',')[0] ?? ADDRESS)).toHaveCount(savedAddress ? 0 : 1);
  await page.getByRole('button', { name: 'Send me a test' }).click();
  await expect(page.getByText(/Test sent to/)).toBeVisible();
  expect(await emailText(page, admin, `[Test] ${subject}`)).toContain('FRESH PAIRS FOR COLD STREETS');
  await shootClean(page, 'admin-campaign-editor');

  // 3. Send now; the job sends in batches and the results page follows it.
  await page.getByRole('button', { name: 'Send now' }).click();
  const dialog = page.getByRole('dialog', { name: 'Send this campaign now?' });
  await dialog.getByRole('button', { name: 'Send now' }).click();
  await expect(page.getByRole('heading', { level: 2, name: 'Results' })).toBeVisible();
  const text = await emailText(page, guest, subject);
  expect(text).toContain('Find a store: ');
  const click = /https?:\/\/\S+\/api\/v1\/email\/c\/[A-Za-z0-9_-]+\/\d+/.exec(text)?.[0];
  const unsubscribe = /https?:\/\/\S+\/unsubscribe#key=[A-Za-z0-9_-]+/.exec(text)?.[0];
  if (!click || !unsubscribe) throw new Error('campaign email has no tracked link or unsubscribe link');
  const mail = await page.request.get(`${MAILPIT}/api/v1/search`, { params: { query: `to:"${guest}" subject:"${subject}"` } });
  const id = ((await mail.json()) as { messages: Array<{ ID: string }> }).messages[0]?.ID;
  const headers = (await (await page.request.get(`${MAILPIT}/api/v1/message/${id}/headers`)).json()) as Record<string, string[]>;
  expect(headers['List-Unsubscribe-Post']).toEqual(['List-Unsubscribe=One-Click']);

  // 4. The guest clicks through (the redirect counts it) and then leaves.
  const clickUrl = new URL(click);
  await page.goto(clickUrl.pathname);
  await expect(page).toHaveURL(/\/stores$/);
  const leaveUrl = new URL(unsubscribe);
  await page.goto(leaveUrl.pathname + leaveUrl.hash);
  await expect(page.getByText(/Emails to e•••/)).toBeVisible();
  await expect(page).toHaveURL(/\/unsubscribe$/);
  await shootClean(page, 'unsubscribe');
  await page.getByRole('button', { name: 'Stop News and offers' }).click();
  await expect(page.getByText("Done. You won't get those emails any more.")).toBeVisible();

  // 5. The results show the send, the click and the unsubscribe.
  const campaignId = sqlRows(`SELECT id FROM campaign WHERE subject = '${subject}'`)[0];
  await expect.poll(() => sqlRows(`SELECT status FROM campaign WHERE id = ${campaignId}`)[0], { timeout: 90_000, intervals: [2000] }).toBe('SENT');
  await page.goto(`/admin/campaigns/${campaignId}`);
  await expect(page.getByText('Sent', { exact: true }).first()).toBeVisible();
  await expect(page.getByRole('row', { name: /\/stores 1/ })).toBeVisible();
  await expect(page.locator('dt', { hasText: 'Unsubscribed' }).locator('xpath=following-sibling::dd')).toHaveText('1');
  await shootClean(page, 'admin-campaign-results');

  await page.goto('/admin/campaigns');
  await expect(page.getByRole('link', { name: `E2E winter ${stamp}` })).toBeVisible();
  await shootClean(page, 'admin-campaigns');

  // 6. The subscriber's consent history, kept after leaving.
  await page.goto(`/admin/subscribers?q=${encodeURIComponent(guest)}`);
  await page.getByRole('button', { name: guest }).click();
  const drawer = page.getByRole('dialog', { name: guest });
  await expect(drawer.getByText('Confirmed by email')).toBeVisible();
  await expect(drawer.getByText(/^Left/)).toBeVisible();
  await shootClean(page, 'admin-subscribers');
});

test('the registration box starts unticked', async ({ page }) => {
  await page.goto('/register');
  await expect(page.getByRole('checkbox', { name: 'Send me news and offers by email' })).not.toBeChecked();
});
