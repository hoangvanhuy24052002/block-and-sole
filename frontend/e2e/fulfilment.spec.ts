import { expect, test, type Page } from '@playwright/test';
import { createAdmin, signInWithNewTwoStep } from './admin-helpers';
import { linkFromEmail, PASSWORD, resetRateLimits, shoot, sql, totp } from './helpers';

test.beforeEach(resetRateLimits);

/**
 * Phase 9 against the running stack: an administrator fulfils a shipped order in two boxes and refunds part of
 * it, hands a store pickup over, suspends and reinstates a customer, and invites a store staff member who
 * accepts by email and signs in to the pickup queue. Test orders are written straight into the tables, paid,
 * with their own payment reference; their refund tasks are stopped at the end so nothing is sent to Stripe.
 */

/** A paid, confirmed order of two lines (2 units and 1 unit, $339.00 with HST), shipped or for pickup. */
function paidOrder(number: string, email: string, pickupStore?: string) {
  const delivery = pickupStore
    ? `'PICKUP', (SELECT id FROM location WHERE code = '${pickupStore}'), NULL, NULL, NULL, NULL`
    : `'STANDARD', NULL, '1 Test St', 'Toronto', 'ON', 'M5V 1A1'`;
  sql(`DO $$
    DECLARE o BIGINT; v RECORD; n INT := 0;
    BEGIN
      INSERT INTO customer_order (order_number, user_id, email, first_name, last_name, delivery_method, pickup_location_id,
          ship_line1, ship_city, ship_province, ship_postal_code, tax_province, subtotal, shipping, tax, total, status,
          payment_status, expires_at, paid_at, created_at, updated_at)
      VALUES ('${number}', (SELECT id FROM app_user WHERE email = '${email}'), '${email}', 'Riley', 'Tester', ${delivery},
          'ON', 300.00, 0, 39.00, 339.00, 'CONFIRMED', 'PAID', now(), now(), now(), now()) RETURNING id INTO o;
      FOR v IN SELECT pv.id, pv.sku, p.name AS product, b.name AS brand, c.name AS colour, pv.size_label, p.tax_category
               FROM product_variant pv JOIN colourway c ON c.id = pv.colourway_id JOIN product p ON p.id = c.product_id
               JOIN brand b ON b.id = p.brand_id ORDER BY pv.id LIMIT 2 LOOP
        n := n + 1;
        INSERT INTO order_item (order_id, variant_id, sku, product_name, brand_name, colourway, size_label, tax_category,
            unit_price, quantity, line_subtotal, discount, line_total)
        VALUES (o, v.id, v.sku, v.product, v.brand, v.colour, v.size_label, v.tax_category, 100.00, 3 - n,
            100.00 * (3 - n), 0, 100.00 * (3 - n));
      END LOOP;
      INSERT INTO order_tax (order_id, tax_type, rate, amount) VALUES (o, 'HST', 0.13, 39.00);
      INSERT INTO payment (order_id, provider, provider_ref, amount, currency, status)
      VALUES (o, 'STRIPE', 'pi_e2e_${number}', 339.00, 'CAD', 'SUCCEEDED');
      INSERT INTO order_status_history (order_id, field, from_status, to_status, note)
      VALUES (o, 'ORDER', 'AWAITING_PAYMENT', 'CONFIRMED', 'Browser test order');
    END $$;`);
}

/** Stops the refund tasks of a test order: its payment reference is made up, so the provider would refuse it. */
function stopRefunds(number: string) {
  sql(`UPDATE outbox_message SET status = 'FAILED', last_error = 'Browser test order' WHERE kind = 'REFUND' AND subject = '${number}' AND status = 'PENDING'`);
}

function nav(page: Page, name: string) {
  return page.getByRole('navigation', { name: 'Admin' }).getByRole('link', { name, exact: true }).click();
}

/** Closes the notifications, so screenshots show the page under them. */
async function shootClean(page: Page, name: string) {
  const close = page.getByRole('button', { name: 'Dismiss notification' });
  while (await close.count() > 0) await close.first().click();
  await shoot(page, name);
}

async function step(page: Page, button: string, toast: string) {
  await page.getByRole('button', { name: button, exact: true }).click();
  await expect(page.getByText(toast)).toBeVisible();
}

test('staff fulfil, refund, hand over pickups and manage customers and staff', async ({ page, browser }) => {
  test.setTimeout(300_000);
  const stamp = Date.now();
  const suffix = String(stamp).slice(-6);
  const adminEmail = `e2e-orders-${stamp}@blockandsole.test`;
  const buyer = `e2e-buyer-${stamp}@blockandsole.test`;
  const recruit = `e2e-recruit-${stamp}@blockandsole.test`;
  const shipNumber = `BS-E${suffix}S`;
  const pickupNumber = `BS-E${suffix}P`;
  const errors: string[] = [];
  page.on('console', (m) => {
    if (m.type() === 'error') errors.push(m.text());
  });

  // A registered customer, whose order this is.
  const shopper = await browser.newPage();
  await shopper.goto('/register');
  await shopper.getByLabel('First name').fill('Riley');
  await shopper.getByLabel('Last name').fill('Tester');
  await shopper.getByRole('textbox', { name: 'Email', exact: true }).fill(buyer);
  await shopper.getByRole('textbox', { name: 'Password', exact: true }).fill(PASSWORD);
  await shopper.getByRole('button', { name: 'Create account' }).click();
  await expect(shopper.getByRole('main').getByRole('status')).toContainText('Check your inbox');
  await shopper.close();
  paidOrder(shipNumber, buyer);
  paidOrder(pickupNumber, buyer, 'ST-TOR-01');

  try {
    await createAdmin(page, adminEmail);
    await signInWithNewTwoStep(page, adminEmail);
    await expect(page.getByRole('heading', { level: 1, name: 'Dashboard' })).toBeVisible();
    await page.getByRole('navigation', { name: 'Admin' }).getByRole('link', { name: 'Orders', exact: true }).click();
    await expect(page.getByRole('heading', { level: 1, name: 'Orders' })).toBeVisible();
    await expect(page.getByText('New, to pick')).toBeVisible();
    await shootClean(page, 'admin-orders');

    // Pick, pack and ship in two boxes.
    await page.getByLabel('Search by order number, name or email').fill(shipNumber);
    await page.getByRole('button', { name: 'Search', exact: true }).click();
    await page.getByRole('link', { name: shipNumber }).click();
    await expect(page.getByRole('heading', { level: 1, name: `Order ${shipNumber}` })).toBeVisible();
    await step(page, 'Start picking', 'Picking started.');
    await step(page, 'Mark packed', 'Marked as packed.');
    await page.getByRole('button', { name: 'Ship a box' }).click();
    let box = page.getByRole('dialog', { name: 'Ship a box' });
    const counts = box.getByRole('spinbutton');
    await counts.nth(0).fill('1');
    await counts.nth(1).fill('0');
    await box.getByLabel(/Tracking number/).fill(`7023${suffix}01`);
    await box.getByRole('button', { name: 'Ship this box' }).click();
    await expect(page.getByText('Box shipped. We emailed the tracking link.')).toBeVisible();
    await page.getByRole('button', { name: 'Ship another box' }).click();
    box = page.getByRole('dialog', { name: 'Ship a box' });
    await box.getByLabel('Carrier').selectOption({ label: 'Other carrier' });
    await box.getByLabel(/Tracking number/).fill(`LOCAL-${suffix}`);
    await box.getByRole('button', { name: 'Ship this box' }).click();
    await expect(box.getByText('Add the tracking link (https://…).')).toBeVisible();
    await box.getByLabel(/Tracking link/).fill(`https://courier.example/track/LOCAL-${suffix}`);
    await box.getByRole('button', { name: 'Ship this box' }).click();
    await expect(page.getByRole('heading', { name: 'Boxes (2)' })).toBeVisible();
    await expect(page.getByText('With the carrier.', { exact: false })).toBeVisible();
    await page.evaluate(() => window.scrollTo(0, 0));
    await shootClean(page, 'admin-order');

    // Both boxes arrive; then a partial refund for one damaged pair.
    await page.getByRole('button', { name: 'Mark delivered' }).first().click();
    await expect(page.getByRole('button', { name: 'Mark delivered' })).toHaveCount(1);
    await page.getByRole('button', { name: 'Mark delivered' }).click();
    await expect(page.getByText('Delivered', { exact: true }).first()).toBeVisible();
    await page.getByRole('button', { name: 'Refund', exact: true }).click();
    const refund = page.getByRole('dialog', { name: 'Refund' });
    await refund.getByRole('combobox').first().selectOption('1');
    await expect(refund.getByLabel(/Amount/)).toHaveValue('113.00');
    await refund.getByLabel('Reason').selectOption({ label: 'Damaged item' });
    await refund.getByLabel(/^Note/).fill('Scuffed toe box on arrival');
    await refund.getByRole('button', { name: 'Refund', exact: true }).click();
    await expect(page.getByText('Refund of $113.00 sent. We emailed the customer.')).toBeVisible();
    await expect(page.getByText('Partly refunded', { exact: true }).first()).toBeVisible();
    await expect(page.getByText('$113.00 · Damaged item')).toBeVisible();
    await page.getByLabel('Add a note').fill('Customer asked for the refund by phone.');
    await page.getByRole('button', { name: 'Save note' }).click();
    await expect(page.getByText('Customer asked for the refund by phone.', { exact: true })).toBeVisible();

    // A store pickup: pick, pack, shelve, then hand over after checking who is collecting.
    await nav(page, 'Pickup queue');
    await page.getByRole('button', { name: 'New', exact: true }).click();
    await page.getByRole('link', { name: new RegExp(pickupNumber) }).click();
    await step(page, 'Start picking', 'Picking started.');
    await step(page, 'Mark packed', 'Marked as packed.');
    await step(page, 'Ready for pickup', 'Ready for pickup. We emailed the customer.');
    await nav(page, 'Pickup queue');
    await expect(page.getByRole('button', { name: 'At the counter', pressed: true })).toBeVisible();
    await page.getByLabel('Search by name or order number').fill(pickupNumber);
    await page.getByRole('button', { name: 'Search', exact: true }).click();
    await expect(page.getByRole('link', { name: new RegExp(pickupNumber) })).toBeVisible();
    await shootClean(page, 'admin-pickups');
    await page.getByRole('link', { name: new RegExp(pickupNumber) }).click();
    await page.getByRole('button', { name: 'Hand over' }).click();
    const handOver = page.getByRole('dialog', { name: 'Hand over the order' });
    await expect(handOver.getByRole('button', { name: 'Mark picked up' })).toBeDisabled();
    await handOver.getByLabel('I checked who is collecting this order').check();
    await handOver.getByRole('button', { name: 'Mark picked up' }).click();
    await expect(page.getByText(`Order ${pickupNumber} picked up.`)).toBeVisible();
    await expect(page.getByText('Picked up', { exact: true }).first()).toBeVisible();

    // Customers: suspend with a reason, then reinstate.
    await nav(page, 'Customers');
    await page.getByLabel('Search by name or email').fill(buyer);
    await page.getByRole('button', { name: 'Search', exact: true }).click();
    await expect(page).toHaveURL(/q=/);
    await expect(page.getByRole('link', { name: 'Riley Tester' })).toHaveCount(1);
    await page.getByRole('link', { name: 'Riley Tester' }).click();
    await expect(page.getByRole('heading', { level: 1, name: 'Riley Tester' })).toBeVisible();
    await expect(page.getByRole('link', { name: shipNumber })).toBeVisible();
    await shootClean(page, 'admin-customer');
    await page.getByRole('button', { name: 'Suspend account' }).click();
    const suspend = page.getByRole('dialog', { name: 'Suspend Riley Tester?' });
    await suspend.getByLabel(/Reason/).fill('Repeated chargebacks under review');
    await suspend.getByRole('button', { name: 'Suspend account' }).click();
    await expect(page.getByRole('status').filter({ hasText: 'Repeated chargebacks under review' })).toBeVisible();
    await page.getByRole('button', { name: 'Reinstate account' }).click();
    await expect(page.getByRole('button', { name: 'Suspend account' })).toBeVisible();

    // Staff: invite a store staff member for Queen Street West.
    await nav(page, 'Staff');
    await expect(page.getByRole('heading', { level: 1, name: 'Staff' })).toBeVisible();
    await page.getByRole('button', { name: 'Invite staff' }).click();
    const invite = page.getByRole('dialog', { name: 'Invite a staff member' });
    await invite.getByLabel(/First name/).fill('Sam');
    await invite.getByLabel(/Last name/).fill('Recruit');
    await invite.getByLabel(/Email/).fill(recruit);
    await invite.getByLabel('Store staff').check();
    await invite.getByRole('button', { name: 'Send invitation' }).click();
    await expect(invite.getByText('Choose the store this person works at.')).toBeVisible();
    await invite.getByRole('combobox', { name: /^Store/ }).selectOption({ label: 'Queen Street West' });
    await invite.getByRole('button', { name: 'Send invitation' }).click();
    await expect(page.getByRole('heading', { level: 1, name: 'Sam Recruit' })).toBeVisible();
    await expect(page.getByText('Invited', { exact: true })).toBeVisible();
    await shootClean(page, 'admin-staff-member');

    // The invitation, in another browser: choose a password, sign in, set up two-step, land on the pickup queue.
    const link = await linkFromEmail(page, recruit, 'invited to the Block & Sole staff area');
    const context = await browser.newContext();
    const staff = await context.newPage();
    await staff.goto(link);
    await expect(staff.getByRole('heading', { level: 1, name: 'Join the Block & Sole team' })).toBeVisible();
    await shoot(staff, 'accept-invitation');
    await staff.getByRole('textbox', { name: 'Password', exact: true }).fill(PASSWORD);
    await staff.getByRole('textbox', { name: 'Confirm new password' }).fill(PASSWORD);
    await staff.getByRole('button', { name: 'Create my password' }).click();
    await expect(staff).toHaveURL(/\/sign-in\?next=%2Fadmin/);
    await staff.getByRole('textbox', { name: 'Email', exact: true }).fill(recruit);
    await staff.getByRole('textbox', { name: 'Password', exact: true }).fill(PASSWORD);
    await staff.getByRole('button', { name: 'Sign in' }).click();
    await staff.getByRole('button', { name: 'Show QR code' }).click();
    const key = (await staff.getByTestId('mfa-key').textContent()) ?? '';
    await staff.getByLabel('6-digit code').fill(totp(key));
    await staff.getByRole('button', { name: 'Turn on two-step sign-in' }).click();
    await staff.getByLabel('I saved my recovery codes').check();
    await staff.getByRole('button', { name: 'Continue' }).click();
    await expect(staff.getByRole('heading', { level: 1, name: 'Pickup queue' })).toBeVisible();
    await expect(staff.getByRole('navigation', { name: 'Admin' }).getByRole('link', { name: 'Orders', exact: true })).toHaveCount(0);
    await context.close();

    // Back in the admin: the account is active; disable it with a reason.
    await page.reload();
    await expect(page.getByText('Active', { exact: true })).toBeVisible();
    await page.getByRole('button', { name: 'Disable account' }).click();
    const disable = page.getByRole('dialog', { name: 'Disable Sam Recruit?' });
    await disable.getByLabel(/Reason/).fill('Left the company');
    await disable.getByRole('button', { name: 'Disable account' }).click();
    await expect(page.getByText('Disabled', { exact: true })).toBeVisible();
    // Disabled accounts sort last; find this one by email.
    await nav(page, 'Staff');
    await page.getByLabel('Search by name or email').fill(recruit);
    await page.getByRole('button', { name: 'Search', exact: true }).click();
    await expect(page).toHaveURL(/q=/);
    await expect(page.getByRole('row').filter({ hasText: recruit })).toContainText('Disabled');
    await shootClean(page, 'admin-staff');
    expect(errors).toEqual([]);
  } finally {
    stopRefunds(shipNumber);
  }
});
