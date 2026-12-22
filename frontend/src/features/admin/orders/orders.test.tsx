import { QueryClientProvider } from '@tanstack/react-query';
import { render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { createMemoryRouter } from 'react-router';
import { RouterProvider } from 'react-router/dom';
import { beforeEach, describe, expect, it } from 'vitest';
import { createQueryClient } from '@/app/queryClient';
import { routes } from '@/app/router';
import { useToasts } from '@/components/ui/toast-store';
import { mockApi, problem, sentTo, signedIn } from '@/test/apiMock';
import { parseAmount, suggestedRefund, unitsLeft } from './options';
import type { AdminOrder, OrderItem } from './types';

const ITEM: OrderItem = {
  id: 1, sku: 'NOR-1-9', productName: 'Ridge Runner', brandName: 'Northline', colourway: 'Black', sizeLabel: 'US M 9',
  quantity: 2, shipped: 0, cancelledQuantity: 0, unitPrice: 100, discount: 0, lineTotal: 200,
};

const ORDER: AdminOrder = {
  orderNumber: 'BS-TEST0001', status: 'PACKED', paymentStatus: 'PAID', deliveryMethod: 'STANDARD',
  customer: { userId: 7, firstName: 'Riley', lastName: 'Chen', email: 'riley@example.test' },
  shippingAddress: ['Riley Chen', '1 Test St', 'Toronto ON  M5V 1A1'],
  items: [ITEM, { ...ITEM, id: 2, sku: 'NOR-1-10', sizeLabel: 'US M 10', quantity: 1, lineTotal: 100 }],
  subtotal: 300, discount: 0, shipping: 0, taxes: [{ type: 'HST', rate: 0.13, amount: 39 }], tax: 39, total: 339,
  giftCardAmount: 0, rewardPoints: 0, rewardDiscount: 0, refundedTotal: 0, refundable: 339, currency: 'CAD', createdAt: '2026-12-10T15:00:00Z', paidAt: '2026-12-10T15:01:00Z',
  shipments: [], refunds: [], notes: [], history: [{ field: 'ORDER', toStatus: 'CONFIRMED', at: '2026-12-10T15:01:00Z' }],
  actions: { start: false, pack: false, ship: true, shipmentStatus: false, ready: false, collect: false, cancel: true, cancelItems: false, refund: true, note: true },
  heldForReturn: false,
};

const MANAGER = signedIn({ firstName: 'Dana', lastName: 'Manager', mfa: 'VERIFIED',
  permissions: ['account.manage', 'order.view', 'order.manage', 'refund.issue'] });

function renderAt(path: string) {
  const router = createMemoryRouter(routes, { initialEntries: [path] });
  render(
    <QueryClientProvider client={createQueryClient()}>
      <RouterProvider router={router} />
    </QueryClientProvider>,
  );
  return router;
}

beforeEach(() => {
  useToasts.setState({ toasts: [] });
});

describe('order helpers', () => {
  it('counts units still to ship', () => {
    expect(unitsLeft(ORDER.items)).toBe(3);
    expect(unitsLeft([{ ...ITEM, shipped: 2 }])).toBe(0);
  });

  it('suggests what was paid for the chosen units, with their share of tax, never above what is left', () => {
    expect(suggestedRefund(ORDER, { 1: 1 })).toBe(113);
    expect(suggestedRefund(ORDER, { 1: 2, 2: 1 })).toBe(339);
    expect(suggestedRefund({ ...ORDER, refundable: 50 }, { 1: 1 })).toBe(50);
    expect(suggestedRefund(ORDER, {})).toBe(0);
  });

  it('reads amounts staff type, and refuses more than two decimals', () => {
    expect(parseAmount('12')).toBe(12);
    expect(parseAmount('$1,012.50')).toBe(1012.5);
    expect(parseAmount('12.505')).toBeNull();
    expect(parseAmount('ten')).toBeNull();
  });

  it('never reads a decimal comma as a bigger amount', () => {
    expect(parseAmount('1,50')).toBeNull();
    expect(parseAmount('12,5')).toBeNull();
    expect(parseAmount('1,50.00')).toBeNull();
    expect(parseAmount('1234,567')).toBeNull();
    expect(parseAmount('1,500')).toBe(1500);
    expect(parseAmount('1,234,567.89')).toBe(1234567.89);
  });

  it('suggests nothing for units that were cancelled', () => {
    const order = { ...ORDER, items: [{ ...ITEM, cancelledQuantity: 1 }] , tax: 26 };
    expect(suggestedRefund(order, { 1: 2 })).toBe(113);
  });
});

describe('orders admin', () => {
  it('opens the pickup queue for store staff, without the full order list', async () => {
    mockApi({
      '/auth/session': signedIn({ mfa: 'VERIFIED', permissions: ['account.manage', 'pickup.manage', 'stock.view'] }),
      '/admin/orders': { items: [], page: 1, pageSize: 25, total: 0 },
    });
    const router = renderAt('/admin');
    expect(await screen.findByRole('heading', { name: 'Pickup queue', level: 1 })).toBeInTheDocument();
    expect(router.state.location.pathname).toBe('/admin/pickups');
    const nav = screen.getAllByRole('navigation', { name: 'Admin' })[0];
    if (!nav) throw new Error('no admin navigation');
    expect(within(nav).queryByRole('link', { name: 'Orders' })).not.toBeInTheDocument();
    expect(await screen.findByText('Nobody is due to pick up right now.')).toBeInTheDocument();
  });

  it('checks the tracking number before shipping a box', async () => {
    mockApi({
      '/auth/session': MANAGER,
      '/admin/orders/BS-TEST0001': ORDER,
      '/admin/orders/BS-TEST0001/shipments': { ...ORDER, status: 'SHIPPED' },
    });
    renderAt('/admin/orders/BS-TEST0001');
    const user = userEvent.setup();
    await user.click(await screen.findByRole('button', { name: 'Ship a box' }));
    const dialog = await screen.findByRole('dialog');
    expect(within(dialog).getByRole('spinbutton', { name: /US M 9/ })).toHaveValue(2);
    await user.type(within(dialog).getByLabelText(/Tracking number/), 'no spaces!');
    await user.click(within(dialog).getByRole('button', { name: 'Ship this box' }));
    expect(await within(dialog).findByText('Use 4 to 60 letters, digits or dashes.')).toBeInTheDocument();
    await user.clear(within(dialog).getByLabelText(/Tracking number/));
    await user.type(within(dialog).getByLabelText(/Tracking number/), '1Z999AA10123456784');
    await user.click(within(dialog).getByRole('button', { name: 'Ship this box' }));
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    expect(useToasts.getState().toasts.map((t) => t.message)).toContain('Box shipped. We emailed the tracking link.');
  });

  it('suggests a refund amount from the chosen units', async () => {
    mockApi({ '/auth/session': MANAGER, '/admin/orders/BS-TEST0001': ORDER });
    renderAt('/admin/orders/BS-TEST0001');
    const user = userEvent.setup();
    await user.click(await screen.findByRole('button', { name: 'Refund' }));
    const dialog = await screen.findByRole('dialog');
    await user.selectOptions(within(dialog).getByRole('combobox', { name: /US M 9/ }), '1');
    expect(within(dialog).getByLabelText(/Amount/)).toHaveValue('113.00');
    await user.clear(within(dialog).getByLabelText(/Amount/));
    await user.type(within(dialog).getByLabelText(/Amount/), '400');
    await user.click(within(dialog).getByRole('button', { name: 'Refund' }));
    expect(await within(dialog).findByText('Refund at most $339.00.')).toBeInTheDocument();
  });

  it('sends what was refunded when the dialog opened, also on a second try', async () => {
    let order = { ...ORDER, refundedTotal: 10, refundable: 329 };
    mockApi({ '/auth/session': MANAGER, '/admin/orders/BS-TEST0001': () => order,
      '/admin/orders/BS-TEST0001/refunds': () => {
        // The first try worked on the server, but its answer never arrived.
        order = { ...order, refundedTotal: 30, refundable: 309 };
        return problem(409, 'STALE_VERSION', '$30.00 has been refunded on this order by now. Check its refunds first.');
      } });
    renderAt('/admin/orders/BS-TEST0001');
    const user = userEvent.setup();
    await user.click(await screen.findByRole('button', { name: 'Refund' }));
    const dialog = await screen.findByRole('dialog');
    await user.type(within(dialog).getByLabelText(/Amount/), '20');
    await user.click(within(dialog).getByRole('button', { name: 'Refund' }));
    expect(await within(dialog).findByText(/has been refunded on this order by now/)).toBeInTheDocument();
    // The page behind catches up; the open dialog still belongs to the old total.
    await waitFor(() => expect(within(dialog).getAllByText(/Up to \$309.00/)).not.toHaveLength(0));
    await user.click(within(dialog).getByRole('button', { name: 'Refund' }));
    await waitFor(() => expect(sentTo('/admin/orders/BS-TEST0001/refunds')).toHaveLength(2));
    expect(sentTo('/admin/orders/BS-TEST0001/refunds').map((r) => r.body?.refundedSoFar)).toEqual([10, 10]);
  });

  it('leaves cancelled units out of the refund and pickup dialogs', async () => {
    mockApi({ '/auth/session': MANAGER, '/admin/orders/BS-TEST0001': { ...ORDER, status: 'READY_FOR_PICKUP', deliveryMethod: 'PICKUP',
      items: [{ ...ITEM, cancelledQuantity: 1 }, { ...ITEM, id: 2, sizeLabel: 'US M 10', quantity: 1, cancelledQuantity: 1 }],
      actions: { ...ORDER.actions, ship: false, collect: true } } });
    renderAt('/admin/orders/BS-TEST0001');
    const user = userEvent.setup();
    await user.click(await screen.findByRole('button', { name: 'Refund' }));
    const refund = await screen.findByRole('dialog');
    expect(within(within(refund).getByRole('combobox', { name: /US M 9/ })).getAllByRole('option')).toHaveLength(2);
    expect(within(refund).queryByRole('combobox', { name: /US M 10/ })).not.toBeInTheDocument();
    await user.click(within(refund).getByRole('button', { name: 'Cancel' }));
    await user.click(await screen.findByRole('button', { name: /Hand over/ }));
    const collect = await screen.findByRole('dialog');
    expect(within(collect).getAllByRole('listitem').map((li) => li.textContent)).toEqual(['1 × Ridge Runner · US M 9']);
  });

  it('shows a refund that failed and sends it again', async () => {
    const refund = { id: 5, amount: 20, giftCardAmount: 0, reason: 'DAMAGED' as const, createdAt: '2026-12-10T16:00:00Z' };
    mockApi({ '/auth/session': MANAGER,
      '/admin/orders/BS-TEST0001': { ...ORDER, refunds: [{ ...refund, status: 'FAILED' }] },
      '/admin/orders/BS-TEST0001/refunds/5/retry': { ...ORDER, refunds: [{ ...refund, status: 'PENDING' }] } });
    renderAt('/admin/orders/BS-TEST0001');
    const user = userEvent.setup();
    expect(await screen.findByText('Failed')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Send again' }));
    expect(await screen.findByText('Sending')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Send again' })).not.toBeInTheDocument();
  });
});

describe('staff invitation', () => {
  it('explains a link without its token', async () => {
    mockApi({ '/auth/session': { authenticated: false } });
    renderAt('/accept-invitation');
    expect(await screen.findByRole('heading', { name: 'This link is incomplete' })).toBeInTheDocument();
  });
});
