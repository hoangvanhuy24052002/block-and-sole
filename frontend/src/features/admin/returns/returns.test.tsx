import { QueryClientProvider } from '@tanstack/react-query';
import { render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { createMemoryRouter } from 'react-router';
import { RouterProvider } from 'react-router/dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { createQueryClient } from '@/app/queryClient';
import { routes } from '@/app/router';
import { useToasts } from '@/components/ui/toast-store';
import { mockApi, signedIn } from '@/test/apiMock';
import { checkRefund } from './options';
import type { AdminReturn, AdminReturnItem } from './types';

const MANAGER = signedIn({ firstName: 'Dana', lastName: 'Manager', mfa: 'VERIFIED',
  permissions: ['account.manage', 'order.view', 'order.manage', 'refund.issue', 'returns.manage'] });

const ITEM: AdminReturnItem = {
  id: 5, orderItemId: 11, sku: 'NOR-1-9', name: 'Ridge Runner', brand: 'Northline', colourway: 'Black', size: 'US M 9', quantity: 1,
  condition: 'SELLABLE', maxRefund: 113, suggestedRefund: 113,
};

const RETURN: AdminReturn = {
  returnNumber: 'RT-TEST0001', orderNumber: 'BS-TEST0001', type: 'RETURN', method: 'MAIL', reason: 'DAMAGED', status: 'RECEIVED',
  customerName: 'Riley Chen', email: 'riley@example.test', guest: false,
  items: [ITEM, { ...ITEM, id: 6, sku: 'NOR-1-10', size: 'US M 10', condition: 'REFUSED', inspectionNote: 'Worn outside' }],
  deliveryRefund: 11.3, orderRefundable: 339, deliveryRefunded: false, locations: [{ id: 1, name: 'Warehouse', type: 'WAREHOUSE' }],
  createdAt: '2026-12-14T15:00:00Z', history: [{ toStatus: 'REQUESTED', at: '2026-12-14T15:00:00Z' }],
  actions: { approve: false, reject: false, receive: false, refund: true },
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

function sentBody(path: string): unknown {
  const call = vi.mocked(fetch).mock.calls.filter(([input]) => String(input instanceof Request ? input.url : input).endsWith(path)).at(-1);
  return call?.[1]?.body ? JSON.parse(String(call[1].body)) : undefined;
}

beforeEach(() => {
  useToasts.setState({ toasts: [] });
});

describe('return refund check', () => {
  it('needs an amount for each accepted item, at most what was paid, and a note when less goes back', () => {
    const items = RETURN.items;
    expect(checkRefund(items, { 5: { amount: '113', note: '' } })).toEqual({
      refunds: [{ returnItemId: 5, amount: 113 }, { returnItemId: 6, amount: 0 }], problems: [], total: 113,
    });
    expect(checkRefund(items, { 5: { amount: '120', note: '' } }).problems).toEqual([{ id: 5, kind: 'tooMuch' }]);
    expect(checkRefund(items, { 5: { amount: '80', note: '' } }).problems).toEqual([{ id: 5, kind: 'note' }]);
    expect(checkRefund(items, { 5: { amount: 'abc', note: '' } }).problems).toEqual([{ id: 5, kind: 'amount' }]);
    expect(checkRefund(items, { 5: { amount: '80', note: 'Scuffed toe' } }).total).toBe(80);
  });
});

describe('returns admin', () => {
  it('lists returns with the waiting counts and filters by status', async () => {
    const calls = mockApi({
      '/auth/session': MANAGER,
      '/admin/returns/counts': { requested: 2, approved: 1, received: 1, completed: 4, rejected: 0 },
      '/admin/returns': { items: [{ returnNumber: 'RT-TEST0001', orderNumber: 'BS-TEST0001', type: 'EXCHANGE', method: 'STORE',
        status: 'REQUESTED', reason: 'TOO_SMALL', customerName: 'Riley Chen', email: 'riley@example.test', guest: true, units: 1,
        createdAt: '2026-12-14T15:00:00Z' }], page: 1, pageSize: 25, total: 1 },
    });
    renderAt('/admin/returns');
    const user = userEvent.setup();
    expect(await screen.findByRole('heading', { name: 'Returns', level: 1 })).toBeInTheDocument();
    expect(await screen.findByRole('link', { name: 'RT-TEST0001' })).toHaveAttribute('href', '/admin/returns/RT-TEST0001');
    expect(screen.getByText('Exchange for another size')).toBeInTheDocument();
    const [showRequested] = screen.getAllByRole('button', { name: 'Show them' });
    if (!showRequested) throw new Error('no Show them button');
    await user.click(showRequested);
    await waitFor(() => expect(calls.some((c) => c.pathname === '/api/v1/admin/returns' && c.searchParams.get('status') === 'REQUESTED')).toBe(true));
  });

  it('prefills the refund, asks for a note when less goes back, and sends every item', async () => {
    mockApi({
      '/auth/session': MANAGER,
      '/admin/returns/RT-TEST0001': RETURN,
      '/admin/returns/RT-TEST0001/refund': { ...RETURN, status: 'COMPLETED', refundAmount: 91.3, actions: { ...RETURN.actions, refund: false } },
    });
    renderAt('/admin/returns/RT-TEST0001');
    const user = userEvent.setup();
    await user.click(await screen.findByRole('button', { name: 'Refund' }));
    const dialog = await screen.findByRole('dialog');
    const amount = within(dialog).getByRole('textbox', { name: /Amount/ });
    expect(amount).toHaveValue('113.00');
    expect(within(dialog).getByText('Refused at inspection: no refund.')).toBeInTheDocument();
    expect(within(dialog).getByRole('button', { name: 'Refund $124.30' })).toBeInTheDocument();

    await user.clear(amount);
    await user.type(amount, '80');
    await user.click(within(dialog).getByRole('button', { name: 'Refund $91.30' }));
    expect(await within(dialog).findByText('Say why less than was paid goes back.')).toBeInTheDocument();
    await user.type(within(dialog).getByRole('textbox', { name: /Note for the customer/ }), 'Scuffed toe');
    await user.click(within(dialog).getByRole('button', { name: 'Refund $91.30' }));
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    expect(sentBody('/admin/returns/RT-TEST0001/refund')).toEqual({ items: [{ returnItemId: 5, amount: 80, note: 'Scuffed toe' }, { returnItemId: 6, amount: 0 }] });
    expect(useToasts.getState().toasts.map((t) => t.message)).toContain('$91.30 refunded.');
  });

  it('needs a condition for every item, and a note for refused ones, before receiving', async () => {
    mockApi({
      '/auth/session': MANAGER,
      '/admin/returns/RT-TEST0001': { ...RETURN, status: 'APPROVED', actions: { approve: false, reject: true, receive: true, refund: false },
        items: RETURN.items.map((i) => ({ ...i, condition: undefined, inspectionNote: undefined })) },
    });
    renderAt('/admin/returns/RT-TEST0001');
    const user = userEvent.setup();
    await user.click(await screen.findByRole('button', { name: 'Receive and inspect' }));
    const dialog = await screen.findByRole('dialog');
    await user.click(within(dialog).getByRole('button', { name: 'Save inspection' }));
    expect(await within(dialog).findAllByText('Choose a condition.')).toHaveLength(2);
    const [first, second] = within(dialog).getAllByRole('combobox', { name: /Condition/ });
    if (!first || !second) throw new Error('no condition fields');
    await user.selectOptions(first, 'SELLABLE');
    await user.selectOptions(second, 'REFUSED');
    await user.click(within(dialog).getByRole('button', { name: 'Save inspection' }));
    expect(await within(dialog).findByText('Say why the item is refused; the customer reads it.')).toBeInTheDocument();
  });
});
