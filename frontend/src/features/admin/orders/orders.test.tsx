import { QueryClientProvider } from '@tanstack/react-query';
import { render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { createMemoryRouter } from 'react-router';
import { RouterProvider } from 'react-router/dom';
import { beforeEach, describe, expect, it } from 'vitest';
import { createQueryClient } from '@/app/queryClient';
import { routes } from '@/app/router';
import { useToasts } from '@/components/ui/toast-store';
import { mockApi, signedIn } from '@/test/apiMock';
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
});

describe('staff invitation', () => {
  it('explains a link without its token', async () => {
    mockApi({ '/auth/session': { authenticated: false } });
    renderAt('/accept-invitation');
    expect(await screen.findByRole('heading', { name: 'This link is incomplete' })).toBeInTheDocument();
  });
});
