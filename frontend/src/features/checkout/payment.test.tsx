import type { ReactNode } from 'react';
import { QueryClientProvider } from '@tanstack/react-query';
import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { createMemoryRouter } from 'react-router';
import { RouterProvider } from 'react-router/dom';
import { describe, expect, it, vi } from 'vitest';
import { createQueryClient } from '@/app/queryClient';
import { routes } from '@/app/router';
import { ANONYMOUS, NAVIGATION, SITE, mockApi, sentTo } from '@/test/apiMock';
import { setLangForTests } from '@/lib/locale';
import { PaymentForm } from './PaymentForm';
import type { OrderView } from './types';

// Stripe's own fields only load from Stripe; what matters here is what our page does around them.
const confirmPayment = vi.hoisted(() => vi.fn());
const elementsOptions = vi.hoisted(() => vi.fn());
vi.mock('@stripe/react-stripe-js', () => ({
  Elements: ({ children, options }: { children: ReactNode; options: unknown }) => {
    elementsOptions(options);
    return <>{children}</>;
  },
  PaymentElement: () => <div>Card fields</div>,
  useStripe: () => ({ confirmPayment }),
  useElements: () => ({}),
}));
vi.mock('./stripe', async (original) => ({ ...await original<typeof import('./stripe')>(), stripeFor: () => Promise.resolve(null) }));

const SHELL = { '/site': SITE, '/navigation': NAVIGATION, '/search/popular': { searches: [] }, '/size-chart': { rows: [] },
  '/auth/session': ANONYMOUS, '/cart': { items: [], savedForLater: [], itemCount: 0, subtotal: 0 } };

const FAILED: OrderView = {
  orderNumber: 'BS-7K2M9QXA', status: 'AWAITING_PAYMENT', paymentStatus: 'FAILED', email: 'sam@example.com', firstName: 'Sam',
  deliveryMethod: 'STANDARD', address: ['1 King St W', 'Toronto, ON M5H 1A1'], items: [], subtotal: 120, discount: 0, shipping: 0,
  taxes: [], tax: 15.6, total: 135.6, giftCardAmount: 0, rewardPoints: 0, rewardDiscount: 0, currency: 'CAD',
  createdAt: '2026-12-15T17:00:00Z', expiresAt: '2026-12-15T17:15:00Z',
};
const START = { orderNumber: 'BS-7K2M9QXA', clientSecret: 'secret', publishableKey: 'pk_test_x', total: 135.6, currency: 'CAD',
  expiresAt: '2026-12-15T17:15:00Z', status: 'AWAITING_PAYMENT', amountDue: 135.6 };

function renderConfirmation() {
  const router = createMemoryRouter(routes, { initialEntries: ['/checkout/confirmation/BS-7K2M9QXA?redirect_status=failed'] });
  render(
    <QueryClientProvider client={createQueryClient()}>
      <RouterProvider router={router} />
    </QueryClientProvider>,
  );
}

describe('paying on a French page (I30)', () => {
  it('shows the card fields in French and comes back to the French confirmation', async () => {
    setLangForTests('fr');
    try {
      confirmPayment.mockResolvedValue({});
      const router = createMemoryRouter([{ path: '/', element: <PaymentForm started={{ ...START, status: 'AWAITING_PAYMENT' }} onPaid={() => undefined} /> }]);
      render(<RouterProvider router={router} />);
      await userEvent.setup().click(await screen.findByRole('button'));
      expect(elementsOptions).toHaveBeenCalledWith(expect.objectContaining({ clientSecret: 'secret', locale: 'fr-CA' }));
      expect(confirmPayment.mock.calls[0]?.[0]).toMatchObject({
        confirmParams: { return_url: `${window.location.origin}/fr/checkout/confirmation/BS-7K2M9QXA` },
      });
    } finally {
      setLangForTests('en');
    }
  });
});

describe('a payment that failed', () => {
  it('says so and lets the customer pay the same order again', async () => {
    let order = FAILED;
    mockApi({ ...SHELL, '/checkout/BS-7K2M9QXA/confirm': () => order, '/checkout/BS-7K2M9QXA/pay': START });
    confirmPayment.mockImplementation(() => {
      order = { ...FAILED, status: 'CONFIRMED', paymentStatus: 'PAID' };
      return Promise.resolve({});
    });
    renderConfirmation();
    const user = userEvent.setup();
    expect(await screen.findByRole('heading', { name: 'Your payment didn’t go through' })).toBeInTheDocument();
    expect(screen.queryByText('Confirming your payment…')).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Try again' }));
    expect(await screen.findByText('Card fields')).toBeInTheDocument();
    expect(sentTo('/checkout/BS-7K2M9QXA/pay')).toHaveLength(1);
    await user.click(screen.getByRole('button', { name: /^Pay/ }));
    expect(await screen.findByRole('heading', { name: 'Thanks, Sam. Your order is confirmed.' })).toBeInTheDocument();
    expect(screen.queryByText('Card fields')).not.toBeInTheDocument();
  });

  it('shows that the order expired when the hold ran out before the second try', async () => {
    let order = FAILED;
    mockApi({ ...SHELL, '/checkout/BS-7K2M9QXA/confirm': () => order,
      '/checkout/BS-7K2M9QXA/pay': () => {
        order = { ...FAILED, status: 'EXPIRED' };
        return { ...START, clientSecret: undefined, status: 'EXPIRED' };
      } });
    renderConfirmation();
    await userEvent.setup().click(await screen.findByRole('button', { name: 'Try again' }));
    expect(await screen.findByRole('heading', { name: 'This order expired' })).toBeInTheDocument();
    expect(screen.queryByText('Card fields')).not.toBeInTheDocument();
  });
});
