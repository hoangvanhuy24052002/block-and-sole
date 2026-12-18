import { QueryClientProvider } from '@tanstack/react-query';
import { render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { createMemoryRouter } from 'react-router';
import { RouterProvider } from 'react-router/dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { createQueryClient } from '@/app/queryClient';
import { routes } from '@/app/router';
import { useToasts } from '@/components/ui/toast-store';
import { ANONYMOUS, NAVIGATION, SITE, mockApi, signedIn } from '@/test/apiMock';
import type { OrderDetail } from '@/features/orders/types';
import { checkPicks, estimate, pickable, toRequest } from './format';
import type { OptionItem, ReturnOptions, ReturnView } from './types';

const SHELL = { '/site': SITE, '/navigation': NAVIGATION, '/search/popular': { searches: [] } };
const CUSTOMER = signedIn({ permissions: ['account.manage', 'returns.request'] });

const RUNNER: OptionItem = {
  orderItemId: 11, name: 'Test Runner', brand: 'Northline', colourway: 'Black/White', size: '9', quantity: 2, returnable: 2,
  paidPerUnit: 67.8, exchangeSizes: [{ sku: 'S-10', size: '10', available: true }, { sku: 'S-11', size: '11', available: false }],
};
const SOCK: OptionItem = { ...RUNNER, orderItemId: 12, name: 'Crew Sock', quantity: 1, returnable: 1, paidPerUnit: 11.3, exchangeSizes: [] };

const OPTIONS: ReturnOptions = {
  orderNumber: 'BS-7K2M9QXA', eligible: true, deliveredAt: '2026-12-12T17:00:00Z', deadline: '2027-01-11T17:00:00Z', windowDays: 30,
  items: [RUNNER, SOCK], returns: [],
};

const VIEW: ReturnView = {
  returnNumber: 'RT-4F7K2M9Q', orderNumber: 'BS-7K2M9QXA', type: 'RETURN', method: 'MAIL', reason: 'TOO_SMALL', status: 'REQUESTED',
  items: [{ id: 1, name: 'Test Runner', brand: 'Northline', colourway: 'Black/White', size: '9', quantity: 1 }],
  deliveryRefunded: false, createdAt: '2026-12-14T17:00:00Z', history: [{ status: 'REQUESTED', at: '2026-12-14T17:00:00Z' }],
};

const ORDER: OrderDetail = {
  orderNumber: 'BS-7K2M9QXA', status: 'DELIVERED', paymentStatus: 'PAID', email: 'sam@example.com', firstName: 'Sam',
  deliveryMethod: 'STANDARD', address: ['1 King St W', 'Toronto, ON M5H 1A1'],
  items: [{ sku: 'S-9', name: 'Test Runner', brand: 'Northline', colourway: 'Black/White', size: '9', quantity: 2,
    unitPrice: 60, discount: 0, lineTotal: 120, productSlug: 'test-runner', cancelledQuantity: 0 }],
  subtotal: 120, discount: 0, shipping: 0, taxes: [{ type: 'HST', rate: 0.13, amount: 15.6 }], tax: 15.6, total: 135.6, giftCardAmount: 0, rewardPoints: 0, rewardDiscount: 0,
  currency: 'CAD', createdAt: '2026-12-10T17:00:00Z', expiresAt: '2026-12-10T17:15:00Z',
  cancellable: false, invoiceAvailable: true, heldForReturn: false, history: [], shipments: [],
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

/** The JSON body of the last request to this path. */
function sentBody(path: string): unknown {
  const call = vi.mocked(fetch).mock.calls.filter(([input]) => String(input instanceof Request ? input.url : input).endsWith(path)).at(-1);
  return call?.[1]?.body ? JSON.parse(String(call[1].body)) : undefined;
}

beforeEach(() => {
  useToasts.setState({ toasts: [] });
});

describe('return helpers', () => {
  it('offers an exchange only when another size is in stock', () => {
    expect(pickable(RUNNER, 'EXCHANGE')).toBe(true);
    expect(pickable(SOCK, 'EXCHANGE')).toBe(false);
    expect(pickable({ ...SOCK, returnable: 0 }, 'RETURN')).toBe(false);
  });

  it('estimates the refund in cents and checks the picks', () => {
    const picks = { 11: { quantity: 2, exchangeSku: '' }, 12: { quantity: 1, exchangeSku: '' } };
    expect(estimate([RUNNER, SOCK], picks)).toBe(146.9);
    expect(checkPicks([RUNNER, SOCK], {}, 'RETURN')).toBe('noItems');
    expect(checkPicks([RUNNER], { 11: { quantity: 1, exchangeSku: '' } }, 'EXCHANGE')).toBe('noSize');
    expect(toRequest([RUNNER, SOCK], { 11: { quantity: 1, exchangeSku: 'S-10' }, 12: { quantity: 1, exchangeSku: '' } },
      { type: 'EXCHANGE', method: 'STORE', reason: 'TOO_SMALL', comment: '  ' }))
      .toEqual({ type: 'EXCHANGE', method: 'STORE', reason: 'TOO_SMALL', items: [{ orderItemId: 11, quantity: 1, exchangeSku: 'S-10' }] });
  });
});

describe('customer returns', () => {
  it('starts a return from a delivered order, checks the form, and opens the new return', async () => {
    mockApi({
      ...SHELL, '/auth/session': CUSTOMER,
      [`/account/orders/${ORDER.orderNumber}`]: ORDER,
      [`/account/orders/${ORDER.orderNumber}/return-options`]: OPTIONS,
      [`/account/orders/${ORDER.orderNumber}/returns`]: VIEW,
      [`/account/returns/${VIEW.returnNumber}`]: VIEW,
    });
    const router = renderAt(`/account/orders/${ORDER.orderNumber}`);
    const user = userEvent.setup();
    await user.click(await screen.findByRole('link', { name: 'Return or exchange' }));
    expect(await screen.findByRole('heading', { name: 'Return or exchange', level: 1 })).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Send return request' }));
    expect(await screen.findByText('Choose at least one item.')).toBeInTheDocument();

    await user.click(screen.getByRole('checkbox', { name: /Test Runner/ }));
    expect(screen.getByText('$67.80')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Send return request' }));
    expect(await screen.findByText('Choose a reason.', { selector: '[role=alert]' })).toBeInTheDocument();

    await user.selectOptions(screen.getByRole('combobox', { name: /Reason/ }), 'TOO_SMALL');
    await user.click(screen.getByRole('radio', { name: /At a store/ }));
    await user.click(screen.getByRole('button', { name: 'Send return request' }));

    expect(await screen.findByRole('heading', { name: 'Return RT-4F7K2M9Q', level: 1 })).toBeInTheDocument();
    expect(router.state.location.pathname).toBe('/account/returns/RT-4F7K2M9Q');
    expect(sentBody(`/account/orders/${ORDER.orderNumber}/returns`)).toEqual({ type: 'RETURN', method: 'STORE', reason: 'TOO_SMALL', items: [{ orderItemId: 11, quantity: 1 }] });
    expect(useToasts.getState().toasts.map((t) => t.message)).toContain('Return RT-4F7K2M9Q sent. We emailed you a copy.');
  });

  it('asks for the new size of an exchange, and lists only sizes in stock', async () => {
    mockApi({ ...SHELL, '/auth/session': CUSTOMER, [`/account/orders/${ORDER.orderNumber}/return-options`]: OPTIONS });
    renderAt(`/account/orders/${ORDER.orderNumber}/return`);
    const user = userEvent.setup();
    await user.click(await screen.findByRole('radio', { name: /Exchange for another size/ }));
    // The sock has no other size, so it can't be picked for an exchange.
    expect(screen.queryByRole('checkbox', { name: /Crew Sock/ })).not.toBeInTheDocument();
    await user.click(screen.getByRole('checkbox', { name: /Test Runner/ }));
    const size = screen.getByRole('combobox', { name: /New size/ });
    expect(within(size).getAllByRole('option').map((o) => o.textContent)).toEqual(['Choose a size', '10']);
    await user.click(screen.getByRole('button', { name: 'Send exchange request' }));
    expect(await screen.findAllByText('Choose the new size for each item.')).not.toHaveLength(0);
  });

  it('explains why an order cannot be returned', async () => {
    mockApi({ ...SHELL, '/auth/session': CUSTOMER, [`/account/orders/${ORDER.orderNumber}/return-options`]: {
      ...OPTIONS, eligible: false, notEligibleReason: 'The 30-day return window for this order has ended.',
      returns: [{ returnNumber: VIEW.returnNumber, orderNumber: ORDER.orderNumber, type: 'RETURN', status: 'COMPLETED', units: 1,
        refundAmount: 67.8, createdAt: VIEW.createdAt }],
    } });
    renderAt(`/account/orders/${ORDER.orderNumber}/return`);
    expect(await screen.findByText('The 30-day return window for this order has ended.')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Send return request' })).not.toBeInTheDocument();
    expect(screen.getByRole('link', { name: /RT-4F7K2M9Q/ })).toHaveAttribute('href', '/account/returns/RT-4F7K2M9Q');
  });

  it('shows the mail instructions once approved', async () => {
    mockApi({ ...SHELL, '/auth/session': CUSTOMER, [`/account/returns/${VIEW.returnNumber}`]: {
      ...VIEW, status: 'APPROVED', returnAddress: 'Block & Sole Returns\n1 Test Way\nToronto ON',
      history: [...VIEW.history, { status: 'APPROVED', at: '2026-12-15T17:00:00Z' }],
    } });
    renderAt(`/account/returns/${VIEW.returnNumber}`);
    expect(await screen.findByText(/write RT-4F7K2M9Q on the parcel/)).toBeInTheDocument();
    expect(screen.getByText(/1 Test Way/)).toBeInTheDocument();
    expect(screen.getAllByText('Approved').length).toBeGreaterThan(0);
  });
});

describe('guest returns', () => {
  it('starts a return from Track order with the number and email in the body', async () => {
    mockApi({
      ...SHELL, '/auth/session': ANONYMOUS, '/orders/track': ORDER, '/orders/track/return-options': OPTIONS,
      '/orders/track/returns': { ...VIEW, method: 'STORE' },
    });
    renderAt('/track-order');
    const user = userEvent.setup();
    await user.type(await screen.findByRole('textbox', { name: /Order number/ }), 'BS-7K2M9QXA');
    await user.type(screen.getByRole('textbox', { name: /Email/ }), 'sam@example.com');
    await user.click(screen.getByRole('button', { name: 'Find my order' }));
    await user.click(await screen.findByRole('button', { name: 'Return or exchange' }));
    await user.click(await screen.findByRole('checkbox', { name: /Crew Sock/ }));
    await user.selectOptions(screen.getByRole('combobox', { name: /Reason/ }), 'DAMAGED');
    await user.click(screen.getByRole('button', { name: 'Send return request' }));
    expect(await screen.findByRole('heading', { name: 'Return RT-4F7K2M9Q', level: 1 })).toBeInTheDocument();
    expect(sentBody('/orders/track/returns')).toEqual({
      orderNumber: 'BS-7K2M9QXA', email: 'sam@example.com',
      request: { type: 'RETURN', method: 'MAIL', reason: 'DAMAGED', items: [{ orderItemId: 12, quantity: 1 }] },
    });
    // Guests can't open the account pages, so the order number is plain text.
    expect(screen.queryByRole('link', { name: 'BS-7K2M9QXA' })).not.toBeInTheDocument();
  });
});
