import { QueryClientProvider } from '@tanstack/react-query';
import { render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { createMemoryRouter } from 'react-router';
import { RouterProvider } from 'react-router/dom';
import { beforeEach, describe, expect, it } from 'vitest';
import { createQueryClient } from '@/app/queryClient';
import { routes } from '@/app/router';
import { ANONYMOUS, IMAGE, NAVIGATION, SITE, mockApi, problem, sentTo } from '@/test/apiMock';
import type { CartView } from '@/features/cart/types';
import type { OptionsView, QuoteView } from '@/features/checkout/types';
import { rememberKey } from './queries';
import type { GiftCardOptions, PurchaseView } from './types';

const SHELL = { '/site': SITE, '/navigation': NAVIGATION, '/search/popular': { searches: [] }, '/size-chart': { rows: [] },
  '/auth/session': ANONYMOUS };
const OPTIONS: GiftCardOptions = { presets: [25, 50, 100, 150, 200], min: 10, max: 500, paymentsAvailable: true };
const CODE = 'ABCD-EFGH-JKLM-N234';

function renderAt(path: string) {
  const router = createMemoryRouter(routes, { initialEntries: [path] });
  render(
    <QueryClientProvider client={createQueryClient()}>
      <RouterProvider router={router} />
    </QueryClientProvider>,
  );
  return router;
}

beforeEach(() => sessionStorage.clear());

describe('gift cards', () => {
  it('offers the preset amounts and checks a custom amount before starting payment', async () => {
    const calls = mockApi({ ...SHELL, '/gift-cards/options': OPTIONS });
    renderAt('/gift-cards');
    const user = userEvent.setup();
    expect(await screen.findByRole('heading', { name: 'Gift cards', level: 1 })).toBeInTheDocument();
    const presets = screen.getByRole('group', { name: 'Suggested amounts' });
    expect(within(presets).getAllByRole('button')).toHaveLength(5);
    expect(within(presets).getByRole('button', { name: '$50.00' })).toHaveAttribute('aria-pressed', 'true');

    const amount = screen.getByRole('textbox', { name: /Amount in dollars/ });
    await user.clear(amount);
    await user.type(amount, '12.50');
    await user.click(screen.getByRole('button', { name: 'Continue to payment' }));
    expect(await screen.findByText('Enter a whole-dollar amount from $10.00 to $500.00.')).toBeInTheDocument();
    expect(calls.some((c) => c.pathname === '/api/v1/gift-cards/purchases')).toBe(false);

    await user.click(within(presets).getByRole('button', { name: '$150.00' }));
    expect(amount).toHaveValue('150');
  });

  it('takes a new key when the recipient changed after a failed try', async () => {
    mockApi({ ...SHELL, '/gift-cards/options': OPTIONS,
      '/gift-cards/purchases': () => problem(503, 'PAYMENTS_UNAVAILABLE', 'We couldn’t reach our payment provider.') });
    renderAt('/gift-cards');
    const user = userEvent.setup();
    const submit = await screen.findByRole('button', { name: 'Continue to payment' });
    const fields = Object.fromEntries(['recipientName', 'recipientEmail', 'senderName', 'buyerEmail'].map((name) => {
      const field = document.querySelector<HTMLInputElement>(`[name="${name}"]`);
      if (!field) throw new Error(`no field ${name}`);
      return [name, field];
    })) as Record<'recipientName' | 'recipientEmail' | 'senderName' | 'buyerEmail', HTMLInputElement>;
    await user.type(fields.recipientName, 'Alex');
    await user.type(fields.recipientEmail, 'typo@example.com');
    await user.type(fields.senderName, 'Jordan');
    await user.type(fields.buyerEmail, 'jordan@example.com');
    for (const tries of [1, 2]) {
      await user.click(submit);
      await waitFor(() => expect(sentTo('/gift-cards/purchases')).toHaveLength(tries));
      await waitFor(() => expect(submit).toBeEnabled());
    }
    await user.clear(fields.recipientEmail);
    await user.type(fields.recipientEmail, 'right@example.com');
    await user.click(submit);
    await waitFor(() => expect(sentTo('/gift-cards/purchases')).toHaveLength(3));
    const [first, retry, changed] = sentTo('/gift-cards/purchases').map((r) => r.key);
    expect(retry).toBe(first);
    expect(changed).not.toBe(first);
  });

  it('shows the purchase as sent only once the server says it is paid', async () => {
    const view: PurchaseView = { purchaseNumber: 'GC-7K2M9QXA', status: 'PAID', paymentStatus: 'PAID', amount: 75, currency: 'CAD',
      recipientName: 'Alex', recipientEmail: 'a•••@example.com', paidAt: '2026-12-15T17:02:00Z' };
    mockApi({ ...SHELL, '/gift-cards/purchases/GC-7K2M9QXA/confirm': view });
    rememberKey('GC-7K2M9QXA', 'key-123456789012345');
    renderAt('/gift-cards/purchase/GC-7K2M9QXA');
    expect(await screen.findByRole('heading', { name: 'Your gift card is on its way' })).toBeInTheDocument();
    expect(screen.getByText(/We emailed the \$75.00 gift card to Alex at a•••@example.com/)).toBeInTheDocument();
  });

  it('does not look a purchase up from another browser', async () => {
    const calls = mockApi({ ...SHELL });
    renderAt('/gift-cards/purchase/GC-7K2M9QXA');
    expect(await screen.findByText(/Open this page in the browser you bought the gift card in/)).toBeInTheDocument();
    expect(calls.some((c) => c.pathname.includes('/gift-cards/purchases'))).toBe(false);
  });

  it('checks a balance and explains a code it cannot find', async () => {
    let found = false;
    mockApi({ ...SHELL, '/gift-cards/balance': () => found
      ? { last4: 'N234', balance: 42.5, currency: 'CAD', status: 'ACTIVE' }
      : problem(400, 'VALIDATION_FAILED', 'Check the form.', [{ field: 'code', code: 'NOT_FOUND', message: 'We can’t find that gift card.' }]) });
    renderAt('/gift-cards/balance');
    const user = userEvent.setup();
    const field = await screen.findByRole('textbox', { name: /Gift card code/ });
    await user.type(field, CODE);
    await user.click(screen.getByRole('button', { name: 'Check balance' }));
    expect(await screen.findByText('We can’t find that gift card.')).toBeInTheDocument();
    found = true;
    await user.click(screen.getByRole('button', { name: 'Check balance' }));
    expect(await screen.findByText('$42.50')).toBeInTheDocument();
    expect(screen.getByText('Gift card ending N234')).toBeInTheDocument();
  });
});

const BAG: CartView = {
  items: [{
    id: 1, sku: 'S-9', size: '9', sizeSystem: 'US_M', width: 'STANDARD', slug: 'test-runner', name: 'Test Runner',
    brand: 'Northline', colourway: 'Black/White', styleCode: 'NOR-1001-100', image: IMAGE, unitPrice: 120,
    regularPrice: 120, discountPercent: 0, priceSeen: 120, lineTotal: 120, quantity: 1, maxQuantity: 10,
    state: 'AVAILABLE', savedForLater: false,
  }],
  savedForLater: [], itemCount: 1, subtotal: 120, savings: 0, currency: 'CAD', readyForCheckout: true, maxQuantity: 10,
  maxLines: 50, discount: 0, couponDiscount: 0, shipping: 0, shippingDiscount: 0, freeShippingRemaining: 0, estimatedTotal: 120,
};
const CHECKOUT_OPTIONS: OptionsView = { paymentsAvailable: false, standardPrice: 9.99, freeThreshold: 99, expressPrice: 19.99, stores: [] };
const QUOTE: QuoteView = { subtotal: 120, discount: 0, couponDiscount: 0, rewardPoints: 0, rewardDiscount: 0, shippingPerk: false, shipping: 0, shippingDiscount: 9.99,
  taxes: [{ type: 'HST', rate: 0.13, amount: 15.6 }], tax: 15.6, total: 135.6, taxProvince: 'ON', amountDue: 135.6 };

describe('paying with a gift card at checkout', () => {
  it('takes the gift card off the total after tax and allows an order with nothing left to pay', async () => {
    const calls = mockApi({ ...SHELL, '/cart': BAG, '/checkout/options': CHECKOUT_OPTIONS,
      '/checkout/quote': () => calls.length > 0 && sentCode
        ? { ...QUOTE, giftCard: { last4: 'N234', balance: 200, applied: 135.6 }, amountDue: 0 }
        : QUOTE });
    let sentCode = false;
    renderAt('/checkout');
    const user = userEvent.setup();
    await user.selectOptions(await screen.findByRole('combobox', { name: /Province/ }), 'ON');
    await user.type(screen.getByRole('textbox', { name: /Postal code/ }), 'M5H 1A1');
    const summary = screen.getByRole('complementary', { name: 'Summary' });
    expect(await within(summary).findByText('$135.60')).toBeInTheDocument();
    // No card payments set up: blocked until a gift card covers the whole order.
    expect(screen.getByRole('button', { name: 'Continue to payment' })).toBeDisabled();

    await user.type(screen.getByRole('textbox', { name: /Gift card code/ }), 'not a code');
    await user.click(screen.getByRole('button', { name: 'Apply' }));
    expect(await screen.findByText('Enter the 16-character code from the gift card email.')).toBeInTheDocument();

    sentCode = true;
    await user.clear(screen.getByRole('textbox', { name: /Gift card code/ }));
    await user.type(screen.getByRole('textbox', { name: /Gift card code/ }), CODE.toLowerCase());
    await user.click(screen.getByRole('button', { name: 'Apply' }));
    expect(await within(summary).findByText('Gift card ····N234')).toBeInTheDocument();
    expect(within(summary).getByText('To pay by card')).toBeInTheDocument();
    expect(within(summary).getByText('$0.00')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Place order' })).toBeEnabled();
    expect(calls.some((c) => c.pathname === '/api/v1/checkout/quote')).toBe(true);
  });
});
