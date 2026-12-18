import { QueryClientProvider } from '@tanstack/react-query';
import { render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { createMemoryRouter } from 'react-router';
import { RouterProvider } from 'react-router/dom';
import { describe, expect, it } from 'vitest';
import { createQueryClient } from '@/app/queryClient';
import { routes } from '@/app/router';
import { ANONYMOUS, NAVIGATION, SITE, mockApi, problem, signedIn } from '@/test/apiMock';
import type { OrderDetail, OrderPage } from './types';

const SHELL = { '/site': SITE, '/navigation': NAVIGATION, '/search/popular': { searches: [] } };

const ORDER: OrderDetail = {
  orderNumber: 'BS-7K2M9QXA', status: 'SHIPPED', paymentStatus: 'PAID', email: 'sam@example.com', firstName: 'Sam',
  deliveryMethod: 'STANDARD', address: ['1 King St W', 'Toronto, ON M5H 1A1'],
  items: [{ sku: 'S-9', name: 'Test Runner', brand: 'Northline', colourway: 'Black/White', size: '9', quantity: 1,
    unitPrice: 120, discount: 0, lineTotal: 120, productSlug: 'test-runner', cancelledQuantity: 0 }],
  subtotal: 120, discount: 0, shipping: 0, taxes: [{ type: 'HST', rate: 0.13, amount: 15.6 }], tax: 15.6, total: 135.6, giftCardAmount: 0, rewardPoints: 0, rewardDiscount: 0,
  currency: 'CAD', createdAt: '2026-12-10T17:00:00Z', paidAt: '2026-12-10T17:02:00Z', expiresAt: '2026-12-10T17:15:00Z',
  cancellable: false, invoiceAvailable: true, heldForReturn: false,
  history: [
    { field: 'ORDER', status: 'CONFIRMED', at: '2026-12-10T17:02:00Z' },
    { field: 'ORDER', status: 'SHIPPED', at: '2026-12-11T15:00:00Z', note: 'Canada Post' },
  ],
  shipments: [{ id: 1, carrier: 'CANADA_POST', carrierName: 'Canada Post', trackingNumber: '7023111122223333',
    trackingUrl: 'https://www.canadapost-postescanada.ca/track-reperage/en#/search?searchFor=7023111122223333',
    status: 'SHIPPED', shippedAt: '2026-12-11T15:00:00Z', items: [{ sku: 'S-9', name: 'Test Runner', size: '9', quantity: 1 }] }],
};

const PAGE: OrderPage = { page: 1, pageSize: 10, total: 1, items: [{ orderNumber: ORDER.orderNumber, status: 'SHIPPED',
  paymentStatus: 'PAID', createdAt: ORDER.createdAt, total: 135.6, currency: 'CAD', itemCount: 1, firstItem: 'Northline Test Runner' }] };

function renderAt(path: string) {
  const router = createMemoryRouter(routes, { initialEntries: [path] });
  render(
    <QueryClientProvider client={createQueryClient()}>
      <RouterProvider router={router} />
    </QueryClientProvider>,
  );
  return router;
}

describe('order history', () => {
  it('lists the customer’s orders and opens one with its shipment and tracking link', async () => {
    mockApi({ ...SHELL, '/auth/session': signedIn(), '/account/orders': PAGE, [`/account/orders/${ORDER.orderNumber}`]: ORDER });
    renderAt('/account/orders');
    const user = userEvent.setup();
    expect(await screen.findByRole('heading', { name: 'Orders', level: 1 })).toBeInTheDocument();
    await user.click(screen.getByRole('link', { name: /BS-7K2M9QXA/ }));

    expect(await screen.findByRole('heading', { name: 'Order BS-7K2M9QXA', level: 1 })).toBeInTheDocument();
    const progress = screen.getByRole('list', { name: 'Order progress' });
    expect(within(progress).getByText('Shipped')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: /Track with Canada Post/ })).toHaveAttribute('href', ORDER.shipments[0]?.trackingUrl);
    expect(screen.getByRole('button', { name: 'Download invoice' })).toBeInTheDocument();
    // Packed or shipped orders cannot be cancelled, so there is no cancel button.
    expect(screen.queryByRole('button', { name: 'Cancel order' })).not.toBeInTheDocument();
    expect(screen.getByText('HST (13%)')).toBeInTheDocument();
  });

  it('asks before cancelling and says the refund amount', async () => {
    let cancelled = false;
    const open = { ...ORDER, status: 'CONFIRMED' as const, cancellable: true, shipments: [] };
    mockApi({
      ...SHELL, '/auth/session': signedIn(),
      [`/account/orders/${ORDER.orderNumber}`]: () => (cancelled
        ? { ...open, status: 'CANCELLED', paymentStatus: 'REFUNDED', cancellable: false } : open),
      [`/account/orders/${ORDER.orderNumber}/cancel`]: () => {
        cancelled = true;
        return { ...open, status: 'CANCELLED', paymentStatus: 'REFUNDED', cancellable: false };
      },
    });
    renderAt(`/account/orders/${ORDER.orderNumber}`);
    const user = userEvent.setup();
    await user.click(await screen.findByRole('button', { name: 'Cancel order' }));
    const dialog = await screen.findByRole('dialog', { name: 'Cancel this order?' });
    expect(within(dialog).getByText(/refund \$135\.60/)).toBeInTheDocument();
    await user.click(within(dialog).getByRole('button', { name: 'Cancel order' }));
    expect(await screen.findByText(/cancelled and refunded in full/)).toBeInTheDocument();
    expect(cancelled).toBe(true);
  });
});

describe('order tracking', () => {
  it('checks the order number, then shows the order for the right email', async () => {
    const calls = mockApi({ ...SHELL, '/auth/session': ANONYMOUS, '/orders/track': ORDER });
    renderAt('/track-order');
    const user = userEvent.setup();
    expect(await screen.findByRole('heading', { name: 'Track your order', level: 1 })).toBeInTheDocument();
    await user.type(screen.getByRole('textbox', { name: /Order number/ }), 'nope');
    await user.type(screen.getByRole('textbox', { name: /Email/ }), 'sam@example.com');
    await user.click(screen.getByRole('button', { name: 'Find my order' }));
    expect(await screen.findByText('Enter an order number like BS-7K2M9QXA.')).toBeInTheDocument();
    expect(calls.some((c) => c.pathname === '/api/v1/orders/track')).toBe(false);

    await user.clear(screen.getByRole('textbox', { name: /Order number/ }));
    await user.type(screen.getByRole('textbox', { name: /Order number/ }), 'bs-7k2m9qxa');
    await user.click(screen.getByRole('button', { name: 'Find my order' }));
    expect(await screen.findByRole('heading', { name: 'Order BS-7K2M9QXA', level: 1 })).toBeInTheDocument();
    // The email travels in the request body, never in the URL.
    expect(calls.every((c) => !c.search.includes('example.com'))).toBe(true);
  });

  it('shows the same message for a wrong number or email', async () => {
    mockApi({ ...SHELL, '/auth/session': ANONYMOUS,
      '/orders/track': () => problem(404, 'NOT_FOUND', 'We couldn\'t find an order with that number and email. Check both and try again.') });
    renderAt('/track-order');
    const user = userEvent.setup();
    await user.type(await screen.findByRole('textbox', { name: /Order number/ }), 'BS-AAAAAAAA');
    await user.type(screen.getByRole('textbox', { name: /Email/ }), 'sam@example.com');
    await user.click(screen.getByRole('button', { name: 'Find my order' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('We couldn\'t find an order with that number and email.');
  });
});
