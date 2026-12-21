import { expect, test, type Page } from '@playwright/test';
import { createAdmin, signInWithNewTwoStep } from './admin-helpers';
import {
  linkFromEmail, liveTestProduct, PASSWORD, resetRateLimits, retireTestProduct, shoot, sql, sqlRows,
} from './helpers';

test.beforeEach(resetRateLimits);

/**
 * Phase 11 against the running stack: a customer asks to return one pair for a refund and to exchange
 * another for a different size; an administrator approves both, receives and inspects the items, and refunds
 * the return. The order is written straight into the tables as delivered and paid, with a made-up payment
 * reference, so its refund task is stopped before anything reaches Stripe.
 */

/** A delivered order of two pairs of the test product: Cloud White 10 ($140) and Night Black 9 ($105), with HST. */
function deliveredOrder(number: string, email: string) {
  sql(`DO $$
    DECLARE o BIGINT; v RECORD;
    BEGIN
      INSERT INTO customer_order (order_number, user_id, email, first_name, last_name, delivery_method, pickup_location_id,
          ship_line1, ship_city, ship_province, ship_postal_code, tax_province, subtotal, shipping, tax, total, status,
          payment_status, expires_at, paid_at, created_at, updated_at)
      VALUES ('${number}', (SELECT id FROM app_user WHERE email = '${email}'), '${email}', 'Riley', 'Tester', 'STANDARD', NULL,
          '1 Test St', 'Toronto', 'ON', 'M5V 1A1', 'ON', 245.00, 0, 31.85, 276.85, 'DELIVERED', 'PAID',
          now() - INTERVAL '6 days', now() - INTERVAL '6 days', now() - INTERVAL '6 days', now()) RETURNING id INTO o;
      FOR v IN SELECT pv.id, pv.sku, p.name AS product, b.name AS brand, c.name AS colour, pv.size_label, p.tax_category,
                      CASE pv.sku WHEN 'E2E-BAG-WHT-10' THEN 140.00 ELSE 105.00 END AS price
               FROM product_variant pv JOIN colourway c ON c.id = pv.colourway_id JOIN product p ON p.id = c.product_id
               JOIN brand b ON b.id = p.brand_id WHERE pv.sku IN ('E2E-BAG-WHT-10', 'E2E-BAG-BLK-9') ORDER BY pv.sku DESC LOOP
        INSERT INTO order_item (order_id, variant_id, sku, product_name, brand_name, colourway, size_label, tax_category,
            unit_price, quantity, line_subtotal, discount, line_total)
        VALUES (o, v.id, v.sku, v.product, v.brand, v.colour, v.size_label, v.tax_category, v.price, 1, v.price, 0, v.price);
      END LOOP;
      INSERT INTO order_tax (order_id, tax_type, rate, amount) VALUES (o, 'HST', 0.13, 31.85);
      INSERT INTO payment (order_id, provider, provider_ref, amount, currency, status)
      VALUES (o, 'STRIPE', 'pi_e2e_${number}', 276.85, 'CAD', 'SUCCEEDED');
      INSERT INTO order_status_history (order_id, field, from_status, to_status, note, created_at) VALUES
        (o, 'ORDER', 'AWAITING_PAYMENT', 'CONFIRMED', 'Browser test order', now() - INTERVAL '6 days'),
        (o, 'ORDER', 'SHIPPED', 'DELIVERED', 'Browser test order', now() - INTERVAL '3 days');
    END $$;`);
}

/** Stops the refund tasks of the test order: its payment reference is made up, so the provider would refuse it. */
function stopRefunds(number: string) {
  sql(`UPDATE outbox_message SET status = 'FAILED', last_error = 'Browser test order' WHERE kind = 'REFUND' AND subject = '${number}' AND status = 'PENDING'`);
}

/**
 * Puts the shared test product's stock back to what {@link liveTestProduct} sets (other specs count it):
 * the returned pairs went back on hand and the exchange sold a size. Corrections are ADJUSTMENT movements.
 */
function restoreTestStock() {
  sql(`WITH wanted AS (
      SELECT i.variant_id, i.location_id,
             GREATEST(i.reserved, CASE WHEN l.code <> 'WH-ON-01' THEN 0 WHEN v.sku = 'E2E-BAG-WHT-9' THEN 0
               WHEN v.sku = 'E2E-BAG-WHT-10' THEN 2 ELSE 20 END) - i.on_hand AS diff
      FROM inventory i JOIN product_variant v ON v.id = i.variant_id JOIN location l ON l.id = i.location_id
      WHERE v.sku LIKE 'E2E-BAG-%'),
    fixed AS (
      UPDATE inventory i SET on_hand = i.on_hand + w.diff FROM wanted w
      WHERE i.variant_id = w.variant_id AND i.location_id = w.location_id AND w.diff <> 0
      RETURNING w.variant_id, w.location_id, w.diff)
    INSERT INTO stock_movement (variant_id, location_id, on_hand_change, reason, reference)
    SELECT variant_id, location_id, diff, 'ADJUSTMENT', 'e2e' FROM fixed`);
}

async function shootClean(page: Page, name: string) {
  const close = page.getByRole('button', { name: 'Dismiss notification' });
  while (await close.count() > 0) await close.first().click();
  await shoot(page, name);
}

test('a customer returns one pair and exchanges another; staff approve, receive and refund', async ({ page, browser }) => {
  test.setTimeout(300_000);
  const stamp = Date.now();
  const suffix = String(stamp).slice(-6);
  const email = `e2e-returner-${stamp}@blockandsole.test`;
  const adminEmail = `e2e-returns-admin-${stamp}@blockandsole.test`;
  const number = `BS-R${suffix}T`;
  const errors: string[] = [];
  page.on('console', (m) => {
    if (m.type() === 'error') errors.push(m.text());
  });

  liveTestProduct();
  try {
    // A registered, confirmed customer with a delivered order.
    await page.goto('/register');
    await page.getByLabel('First name').fill('Riley');
    await page.getByLabel('Last name').fill('Tester');
    await page.getByRole('textbox', { name: 'Email', exact: true }).fill(email);
    await page.getByRole('textbox', { name: 'Password', exact: true }).fill(PASSWORD);
    await page.getByRole('button', { name: 'Create account' }).click();
    await expect(page.getByRole('main').getByRole('status')).toContainText('Check your inbox');
    await page.goto(await linkFromEmail(page, email, 'Confirm your email'));
    await expect(page.getByRole('heading', { level: 1, name: 'Email confirmed' })).toBeVisible();
    deliveredOrder(number, email);
    await page.goto('/sign-in');
    await page.getByRole('textbox', { name: 'Email', exact: true }).fill(email);
    await page.getByRole('textbox', { name: 'Password', exact: true }).fill(PASSWORD);
    await page.getByRole('button', { name: 'Sign in' }).click();
    await expect(page.getByRole('heading', { level: 1, name: 'Profile' })).toBeVisible();

    // Return the white pair for a refund, by mail.
    await page.goto(`/account/orders/${number}`);
    await page.getByRole('link', { name: 'Return or exchange' }).click();
    await expect(page.getByRole('heading', { level: 1, name: 'Return or exchange' })).toBeVisible();
    await expect(page.getByText(/You have until/)).toBeVisible();
    await shootClean(page, 'return-request');
    await page.getByRole('checkbox', { name: /Bag Test Runner/ }).first().click();
    await expect(page.getByText('$158.20', { exact: true })).toBeVisible();
    await page.getByRole('combobox', { name: /Reason/ }).selectOption({ label: 'Too small' });
    await page.getByRole('button', { name: 'Send return request' }).click();
    await expect(page.getByRole('heading', { level: 1, name: /^Return RT-/ })).toBeVisible();
    const refundNumber = new URL(page.url()).pathname.split('/').pop() ?? '';
    expect(refundNumber).toMatch(/^RT-[0-9A-Z]{8}$/);
    await expect(page.getByText(/checking your request/)).toBeVisible();
    await shootClean(page, 'return-requested');

    // Exchange the black pair for size 10, dropped off at a store. The white pair is already in a return.
    await page.goto(`/account/orders/${number}/return`);
    await page.getByRole('radio', { name: /Exchange for another size/ }).check();
    await expect(page.getByRole('checkbox', { name: /Bag Test Runner/ })).toHaveCount(1);
    await page.getByRole('checkbox', { name: /Bag Test Runner/ }).click();
    await page.getByRole('combobox', { name: /New size/ }).selectOption({ label: '10' });
    await page.getByRole('combobox', { name: /Reason/ }).selectOption({ label: 'Too small' });
    await page.getByRole('radio', { name: /At a store/ }).check();
    await page.getByRole('button', { name: 'Send exchange request' }).click();
    await expect(page.getByRole('heading', { level: 1, name: /^Exchange RT-/ })).toBeVisible();
    const exchangeNumber = new URL(page.url()).pathname.split('/').pop() ?? '';
    await page.getByRole('navigation', { name: 'Account sections' }).getByRole('link', { name: 'Returns' }).click();
    await expect(page.getByRole('link', { name: new RegExp(refundNumber) })).toBeVisible();
    await expect(page.getByRole('link', { name: new RegExp(exchangeNumber) })).toBeVisible();
    await shootClean(page, 'account-returns');

    // Staff: approve, receive and refund the return; approve and receive the exchange.
    const staffContext = await browser.newContext({ baseURL: test.info().project.use.baseURL });
    const admin = await staffContext.newPage();
    await createAdmin(admin, adminEmail);
    await signInWithNewTwoStep(admin, adminEmail);
    await admin.getByRole('navigation', { name: 'Admin' }).getByRole('link', { name: 'Returns', exact: true }).click();
    await expect(admin.getByRole('heading', { level: 1, name: 'Returns' })).toBeVisible();
    await admin.getByLabel('Search by return or order number, name or email').fill(number);
    await admin.getByRole('button', { name: 'Search', exact: true }).click();
    await expect(admin.getByRole('link', { name: refundNumber })).toBeVisible();
    await shootClean(admin, 'admin-returns');

    await admin.getByRole('link', { name: refundNumber }).click();
    await expect(admin.getByRole('heading', { level: 1, name: `Return ${refundNumber}` })).toBeVisible();
    await admin.getByRole('button', { name: 'Approve', exact: true }).click();
    await expect(admin.getByText('Return approved. The customer has the instructions.')).toBeVisible();
    await admin.getByRole('button', { name: 'Receive and inspect' }).click();
    let dialog = admin.getByRole('dialog');
    await dialog.getByRole('combobox', { name: /Condition/ }).selectOption('SELLABLE');
    await dialog.getByRole('button', { name: 'Save inspection' }).click();
    await expect(admin.getByText('Items received and inspected.')).toBeVisible();
    await admin.getByRole('button', { name: 'Refund', exact: true }).click();
    dialog = admin.getByRole('dialog');
    await expect(dialog.getByLabel(/Amount/)).toHaveValue('158.20');
    await dialog.getByRole('button', { name: 'Refund $158.20' }).click();
    await expect(admin.getByText('$158.20 refunded.')).toBeVisible();
    stopRefunds(number);
    await expect(admin.getByText('Refunded. Nothing more to do.')).toBeVisible();
    await shootClean(admin, 'admin-return-refunded');

    await admin.goto(`/admin/returns/${exchangeNumber}`);
    await admin.getByRole('button', { name: 'Approve and set the new size aside' }).click();
    await expect(admin.getByText('Return approved. The customer has the instructions.')).toBeVisible();
    const replacement = sqlRows(`SELECT o.order_number FROM customer_order o JOIN return_request r ON r.replacement_order_id = o.id
      WHERE r.return_number = '${exchangeNumber}'`)[0] ?? '';
    expect(replacement).toMatch(/^BS-/);
    await expect(admin.getByRole('link', { name: replacement })).toBeVisible();
    await admin.getByRole('button', { name: 'Receive and inspect' }).click();
    dialog = admin.getByRole('dialog');
    await dialog.getByRole('combobox', { name: /Received at/ }).selectOption({ label: 'Queen Street West' });
    await dialog.getByRole('combobox', { name: /Condition/ }).selectOption('SELLABLE');
    await dialog.getByRole('button', { name: 'Save inspection' }).click();
    await expect(admin.getByText('Exchange received. The new size can ship.')).toBeVisible();
    await expect(admin.getByText('Exchange complete. The new size ships with the exchange order.')).toBeVisible();
    await shootClean(admin, 'admin-exchange-complete');
    await staffContext.close();

    // The customer sees the refund and the exchange done; the white pair went back in stock.
    await page.goto(`/account/returns/${refundNumber}`);
    await expect(page.getByText(/We refunded \$158\.20/)).toBeVisible();
    await shootClean(page, 'return-completed');
    await page.goto(`/account/returns/${exchangeNumber}`);
    await expect(page.getByText(new RegExp(`The new size ships in order ${replacement}`))).toBeVisible();
    expect(sqlRows(`SELECT count(*) FROM stock_movement WHERE reason = 'RETURNED' AND reference IN ('${refundNumber}', '${exchangeNumber}')`))
      .toEqual(['2']);
    expect(sqlRows(`SELECT payment_status FROM customer_order WHERE order_number = '${number}'`)).toEqual(['PARTIALLY_REFUNDED']);
    expect(errors).toEqual([]);
  } finally {
    stopRefunds(number);
    restoreTestStock();
    retireTestProduct();
  }
});
