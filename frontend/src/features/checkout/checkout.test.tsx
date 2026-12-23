import { QueryClientProvider } from '@tanstack/react-query';
import { render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { createMemoryRouter } from 'react-router';
import { RouterProvider } from 'react-router/dom';
import { describe, expect, it } from 'vitest';
import { createQueryClient } from '@/app/queryClient';
import { routes } from '@/app/router';
import { ANONYMOUS, IMAGE, NAVIGATION, SITE, mockApi, problem, sentTo, signedIn } from '@/test/apiMock';
import type { CartView } from '@/features/cart/types';
import type { OptionsView, OrderView, QuoteView } from './types';

const SHELL = { '/site': SITE, '/navigation': NAVIGATION, '/search/popular': { searches: [] }, '/size-chart': { rows: [] },
  '/auth/session': ANONYMOUS };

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

const OPTIONS: OptionsView = { paymentsAvailable: true, standardPrice: 9.99, freeThreshold: 99, expressPrice: 19.99,
  stores: [{ id: 7, name: 'Block & Sole Queen West', city: 'Toronto', province: 'ON' }] };

const QUOTE: QuoteView = { subtotal: 120, discount: 0, couponDiscount: 0, rewardPoints: 0, rewardDiscount: 0, shippingPerk: false, shipping: 0, shippingDiscount: 9.99,
  taxes: [{ type: 'HST', rate: 0.13, amount: 15.6 }], tax: 15.6, total: 135.6, taxProvince: 'ON', amountDue: 135.6 };

const ORDER: OrderView = {
  orderNumber: 'BS-7K2M9QXA', status: 'CONFIRMED', paymentStatus: 'PAID', email: 'sam@example.com', firstName: 'Sam',
  deliveryMethod: 'STANDARD', address: ['1 King St W', 'Toronto, ON M5H 1A1'],
  items: [{ sku: 'S-9', name: 'Test Runner', brand: 'Northline', colourway: 'Black/White', size: '9', quantity: 1,
    unitPrice: 120, discount: 0, lineTotal: 120 }],
  subtotal: 120, discount: 0, shipping: 0, taxes: [{ type: 'HST', rate: 0.13, amount: 15.6 }], tax: 15.6, total: 135.6, giftCardAmount: 0, rewardPoints: 0, rewardDiscount: 0,
  currency: 'CAD', createdAt: '2026-12-15T17:00:00Z', paidAt: '2026-12-15T17:02:00Z', expiresAt: '2026-12-15T17:15:00Z',
};

function renderAt(path: string) {
  const router = createMemoryRouter(routes, { initialEntries: [path] });
  render(
    <QueryClientProvider client={createQueryClient()}>
      <RouterProvider router={router} />
    </QueryClientProvider>,
  );
  return router;
}

describe('checkout', () => {
  it('prices delivery and tax from the server once the destination is complete', async () => {
    const calls = mockApi({ ...SHELL, '/cart': BAG, '/checkout/options': OPTIONS, '/checkout/quote': QUOTE });
    renderAt('/checkout');
    const user = userEvent.setup();
    expect(await screen.findByRole('heading', { name: 'Checkout', level: 1 })).toBeInTheDocument();
    expect(screen.getByText('Delivery and tax are added once you enter where it’s going.')).toBeInTheDocument();
    expect(calls.some((c) => c.pathname === '/api/v1/checkout/quote')).toBe(false);

    await user.selectOptions(screen.getByRole('combobox', { name: /Province/ }), 'ON');
    await user.type(screen.getByRole('textbox', { name: /Postal code/ }), 'M5H 1A1');
    const summary = screen.getByRole('complementary', { name: 'Summary' });
    expect(await within(summary).findByText('HST (13%)')).toBeInTheDocument();
    expect(within(summary).getByText('$135.60')).toBeInTheDocument();
    expect(screen.getByRole('radio', { name: /Pick up in store/ })).toBeInTheDocument();
  });

  it('checks the form before placing anything', async () => {
    const calls = mockApi({ ...SHELL, '/cart': BAG, '/checkout/options': OPTIONS, '/checkout/quote': QUOTE });
    renderAt('/checkout');
    const user = userEvent.setup();
    await user.click(await screen.findByRole('button', { name: 'Continue to payment' }));
    expect(await screen.findByText('Enter a valid email address.')).toBeInTheDocument();
    expect(calls.some((c) => c.pathname === '/api/v1/checkout')).toBe(false);
  });

  it('pauses checkout with a clear message when payments are not set up', async () => {
    mockApi({ ...SHELL, '/cart': BAG, '/checkout/options': { ...OPTIONS, paymentsAvailable: false },
      '/checkout': () => problem(503, 'PAYMENTS_UNAVAILABLE', 'Online payment isn’t available right now.') });
    renderAt('/checkout');
    expect(await screen.findByRole('alert')).toHaveTextContent('Online payment isn’t available right now');
    expect(screen.getByRole('button', { name: 'Continue to payment' })).toBeDisabled();
  });

  it('keeps the key for a retry, and takes a new one when the details changed', async () => {
    mockApi({ ...SHELL, '/cart': BAG, '/checkout/options': OPTIONS, '/checkout/quote': QUOTE,
      '/checkout': () => problem(503, 'PAYMENTS_UNAVAILABLE', 'We couldn’t reach our payment provider.') });
    renderAt('/checkout');
    const user = userEvent.setup();
    await user.type(await screen.findByRole('textbox', { name: /Email/ }), 'sam@example.com');
    await user.type(screen.getByRole('textbox', { name: /First name/ }), 'Sam');
    await user.type(screen.getByRole('textbox', { name: /Last name/ }), 'Lee');
    await user.type(screen.getByRole('textbox', { name: /Street address/ }), '1 King St W');
    await user.type(screen.getByRole('textbox', { name: /City/ }), 'Toronto');
    await user.selectOptions(screen.getByRole('combobox', { name: /Province/ }), 'ON');
    await user.type(screen.getByRole('textbox', { name: /Postal code/ }), 'M5H 1A1');
    const submit = screen.getByRole('button', { name: 'Continue to payment' });
    await user.click(submit);
    await waitFor(() => expect(sentTo('/checkout')).toHaveLength(1));
    await waitFor(() => expect(submit).toBeEnabled());
    await user.click(submit);
    await waitFor(() => expect(sentTo('/checkout')).toHaveLength(2));
    await waitFor(() => expect(submit).toBeEnabled());
    await user.type(screen.getByRole('textbox', { name: /Street address/ }), ' Unit 5');
    await user.click(submit);
    await waitFor(() => expect(sentTo('/checkout')).toHaveLength(3));
    const [first, retry, changed] = sentTo('/checkout').map((r) => r.key);
    expect(first).toBeTruthy();
    expect(retry).toBe(first);
    expect(changed).not.toBe(first);
  });

  it('sends an empty bag back to the bag page', async () => {
    mockApi({ ...SHELL, '/cart': { ...BAG, items: [], itemCount: 0, subtotal: 0, readyForCheckout: false },
      '/checkout/options': OPTIONS });
    const router = renderAt('/checkout');
    expect(await screen.findByRole('heading', { name: 'Bag', level: 1 })).toBeInTheDocument();
    expect(router.state.location.pathname).toBe('/bag');
  });

  it('shows the confirmed order only after the server says it is paid', async () => {
    mockApi({ ...SHELL, '/cart': BAG, '/checkout/BS-7K2M9QXA/confirm': ORDER });
    renderAt('/checkout/confirmation/BS-7K2M9QXA');
    expect(await screen.findByRole('heading', { name: 'Thanks, Sam. Your order is confirmed.' })).toBeInTheDocument();
    expect(screen.getByText('Order BS-7K2M9QXA')).toBeInTheDocument();
    expect(screen.getByText('1 King St W, Toronto, ON M5H 1A1')).toBeInTheDocument();
  });

  it('says it is still confirming while the payment is pending', async () => {
    mockApi({ ...SHELL, '/cart': BAG,
      '/checkout/BS-7K2M9QXA/confirm': { ...ORDER, status: 'AWAITING_PAYMENT', paymentStatus: 'PENDING', paidAt: undefined } });
    renderAt('/checkout/confirmation/BS-7K2M9QXA');
    expect(await screen.findByRole('heading', { name: 'Confirming your payment…' })).toBeInTheDocument();
  });

  it('offers checkout from the bag when every line is ready', async () => {
    mockApi({ ...SHELL, '/cart': BAG });
    renderAt('/bag');
    expect(await screen.findByRole('link', { name: 'Checkout' })).toHaveAttribute('href', '/checkout');
  });

  /** Fills in everything checkout asks for. */
  async function fillIn(user: ReturnType<typeof userEvent.setup>) {
    await user.type(await screen.findByRole('textbox', { name: /Email/ }), 'sam@example.com');
    await user.type(screen.getByRole('textbox', { name: /First name/ }), 'Sam');
    await user.type(screen.getByRole('textbox', { name: /Last name/ }), 'Lee');
    await user.type(screen.getByRole('textbox', { name: /Street address/ }), '1 King St W');
    await user.type(screen.getByRole('textbox', { name: /City/ }), 'Toronto');
    await user.selectOptions(screen.getByRole('combobox', { name: /Province/ }), 'ON');
    await user.type(screen.getByRole('textbox', { name: /Postal code/ }), 'M5H 1A1');
  }

  it('starts a new order when the last try ran out of time', async () => {
    const old = { orderNumber: 'BS-OLD', publishableKey: 'pk_test_x', total: 135.6, currency: 'CAD', expiresAt: '2026-12-15T17:15:00Z',
      status: 'EXPIRED', amountDue: 135.6 };
    let answers = 0;
    mockApi({ ...SHELL, '/cart': BAG, '/checkout/options': OPTIONS, '/checkout/quote': QUOTE,
      '/checkout': () => (answers++ === 0 ? old : problem(503, 'PAYMENTS_UNAVAILABLE', 'We couldn’t reach our payment provider.')) });
    renderAt('/checkout');
    const user = userEvent.setup();
    await fillIn(user);
    await user.click(screen.getByRole('button', { name: 'Continue to payment' }));
    await waitFor(() => expect(sentTo('/checkout')).toHaveLength(2));
    const [first, second] = sentTo('/checkout').map((r) => r.key);
    expect(second).not.toBe(first);
    // Never locked without a payment form.
    expect(await screen.findByRole('button', { name: 'Continue to payment' })).toBeEnabled();
    expect(screen.getByRole('textbox', { name: /Email/ })).toBeEnabled();
  });

  it('fills in a signed-in customer’s details however late the session arrives', async () => {
    let answer: (r: Response) => void = () => undefined;
    const late = new Promise<Response>((done) => { answer = done; });
    mockApi({ ...SHELL, '/auth/session': () => late, '/cart': BAG, '/checkout/options': OPTIONS, '/checkout/quote': QUOTE });
    renderAt('/checkout');
    await new Promise((done) => setTimeout(done, 500));
    answer(new Response(JSON.stringify(signedIn()), { status: 200, headers: { 'Content-Type': 'application/json' } }));
    expect(await screen.findByRole('textbox', { name: /Email/ })).toHaveValue('avery@example.com');
    expect(screen.getByRole('textbox', { name: /First name/ })).toHaveValue('Avery');
  });

  it('names each discount on the confirmation', async () => {
    mockApi({ ...SHELL, '/cart': BAG, '/checkout/BS-7K2M9QXA/confirm': { ...ORDER, discount: 30, promotionName: 'Winter sale',
      promotionDiscount: 20, rewardPoints: 1000, rewardDiscount: 10 } });
    renderAt('/checkout/confirmation/BS-7K2M9QXA');
    expect(await screen.findByText(/Winter sale/)).toBeInTheDocument();
    expect(screen.getByText('−$20.00')).toBeInTheDocument();
    expect(screen.getByText('−$10.00')).toBeInTheDocument();
    expect(screen.queryByText(/Promo code/)).not.toBeInTheDocument();
  });
});
