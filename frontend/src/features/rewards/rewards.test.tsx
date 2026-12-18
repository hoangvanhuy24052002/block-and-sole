import { QueryClientProvider } from '@tanstack/react-query';
import { render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { createMemoryRouter } from 'react-router';
import { RouterProvider } from 'react-router/dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { createQueryClient } from '@/app/queryClient';
import { routes } from '@/app/router';
import { useToasts } from '@/components/ui/toast-store';
import { ANONYMOUS, IMAGE, NAVIGATION, SITE, mockApi, signedIn } from '@/test/apiMock';
import type { CartView, RewardView } from '@/features/cart/types';
import type { ProgramView, RewardsView } from './types';

const SHELL = { '/site': SITE, '/navigation': NAVIGATION, '/search/popular': { searches: [] }, '/size-chart': { rows: [] } };
const MEMBER = signedIn({ permissions: ['account.manage', 'rewards.use'] });

const PROGRAM: ProgramView = {
  levels: [
    { code: 'STARTER', name: 'Starter', spend: 0, pointsPerDollar: 10, freeStandard: false, freeExpress: false },
    { code: 'STREET', name: 'Street Member', spend: 250, pointsPerDollar: 12, freeStandard: true, freeExpress: false },
    { code: 'GOLD', name: 'Gold Sole', spend: 600, pointsPerDollar: 14, freeStandard: true, freeExpress: false },
    { code: 'ELITE', name: 'Elite Collector', spend: 1200, pointsPerDollar: 16, freeStandard: true, freeExpress: true },
  ],
  redeemPoints: 1000, redeemValue: 5, redeemMaxPercent: 50, signupBonus: 500, birthdayBonus: 1000, reviewBonus: 100,
  reviewMonthlyLimit: 5, expiryMonths: 12,
  earlyReleaseMinutes: 30,
};

const MINE: RewardsView = {
  summary: {
    level: 'STREET', balance: 3200, value: 15, spend: 300, nextLevel: 'GOLD', spendToNext: 300, pointsPerDollar: 12,
    expiresAt: '2027-12-01T05:00:00Z', birthdayOnFile: false,
  },
  history: {
    items: [
      { id: 2, kind: 'EARN', points: 2700, balanceAfter: 3200, orderNumber: 'BS-7K2M9QXA', createdAt: '2026-12-01T17:00:00Z' },
      { id: 1, kind: 'SIGNUP', points: 500, balanceAfter: 500, createdAt: '2026-11-20T17:00:00Z' },
    ],
    page: 1, pageSize: 10, total: 2,
  },
};

const REWARD: RewardView = {
  level: 'STREET', balance: 3200, requested: 0, points: 0, discount: 0, maxPoints: 3000, stepPoints: 1000, stepValue: 5,
  freeShipping: true,
};

const BAG: CartView = {
  items: [{
    id: 1, sku: 'S-9', size: '9', sizeSystem: 'US_M', width: 'STANDARD', slug: 'test-runner', name: 'Test Runner',
    brand: 'Northline', colourway: 'Black/White', styleCode: 'NOR-1001-100', image: IMAGE, unitPrice: 60,
    regularPrice: 60, discountPercent: 0, priceSeen: 60, lineTotal: 60, quantity: 1, maxQuantity: 10,
    state: 'AVAILABLE', savedForLater: false,
  }],
  savedForLater: [], itemCount: 1, subtotal: 60, savings: 0, currency: 'CAD', readyForCheckout: true, maxQuantity: 10,
  maxLines: 50, discount: 0, couponDiscount: 0, shipping: 0, shippingDiscount: 9.99, freeShippingRemaining: 0, estimatedTotal: 60,
  reward: REWARD,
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

function lastCall(path: string) {
  return vi.mocked(fetch).mock.calls.filter(([input]) => String(input instanceof Request ? input.url : input).endsWith(path)).at(-1);
}

beforeEach(() => {
  useToasts.setState({ toasts: [] });
});

describe('rewards in the bag', () => {
  it('offers whole steps up to the most the bag can take, and sends the choice', async () => {
    mockApi({
      ...SHELL, '/auth/session': MEMBER, '/cart': BAG,
      '/cart/reward': () => ({ ...BAG, discount: 10, estimatedTotal: 50, reward: { ...REWARD, requested: 2000, points: 2000, discount: 10 } }),
    });
    renderAt('/bag');
    const user = userEvent.setup();
    const select = await screen.findByRole('combobox', { name: /Points to use/ });
    expect(within(select).getAllByRole('option').map((o) => o.textContent))
      .toEqual(['Don’t use points', '1,000 points (−$5.00)', '2,000 points (−$10.00)', '3,000 points (−$15.00)']);
    expect(screen.getByText('You have 3,200 points.')).toBeInTheDocument();
    expect(screen.getByText('Free (Rewards)')).toBeInTheDocument();

    await user.selectOptions(select, '2000');
    expect(await screen.findByText('Rewards (2,000 points)')).toBeInTheDocument();
    expect(screen.getByText('−$10.00')).toBeInTheDocument();
    const call = lastCall('/cart/reward');
    expect(call?.[1]?.method).toBe('PUT');
    expect(JSON.parse(String(call?.[1]?.body))).toEqual({ points: 2000 });
    expect(useToasts.getState().toasts.map((t) => t.message)).toContain('2,000 points will come off your order.');
  });

  it('explains how many points are needed when there are too few', async () => {
    mockApi({ ...SHELL, '/auth/session': MEMBER, '/cart': { ...BAG, reward: { ...REWARD, balance: 400, maxPoints: 0 } } });
    renderAt('/bag');
    expect(await screen.findByText('Collect 1,000 points to take $5.00 off an order.')).toBeInTheDocument();
    expect(screen.queryByRole('combobox', { name: /Points to use/ })).not.toBeInTheDocument();
  });

  it('shows nothing about points to guests', async () => {
    mockApi({ ...SHELL, '/auth/session': ANONYMOUS, '/cart': { ...BAG, reward: undefined } });
    renderAt('/bag');
    expect(await screen.findByRole('heading', { name: /bag/i, level: 1 })).toBeInTheDocument();
    expect(screen.queryByText('Block & Sole Rewards')).not.toBeInTheDocument();
  });
});

describe('rewards pages', () => {
  it('shows the member their level, points, progress and history', async () => {
    mockApi({ ...SHELL, '/auth/session': MEMBER, '/rewards/program': PROGRAM, '/account/rewards': MINE });
    renderAt('/account/rewards');
    expect(await screen.findByRole('heading', { name: 'My rewards', level: 1 })).toBeInTheDocument();
    expect(screen.getByText('3,200')).toBeInTheDocument();
    expect(screen.getByText('Worth $15.00 off')).toBeInTheDocument();
    expect(screen.getByText('$300.00 more to reach Gold Sole')).toBeInTheDocument();
    const grid = screen.getByRole('progressbar', { name: 'Spend toward the top level' });
    expect(grid).toHaveAttribute('aria-valuenow', '300');
    expect(grid).toHaveAttribute('aria-valuetext', '$300.00 spent in 12 months, level Street Member');
    expect(screen.getByText('Points earned')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'BS-7K2M9QXA' })).toHaveAttribute('href', '/account/orders/BS-7K2M9QXA');
    expect(screen.getByText('+2,700')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Add it to your profile' })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Rewards' })).toHaveAttribute('href', '/account/rewards');
  });

  it('explains the program to guests with a way to join', async () => {
    mockApi({ ...SHELL, '/auth/session': ANONYMOUS, '/rewards/program': PROGRAM });
    renderAt('/rewards');
    expect(await screen.findByRole('heading', { name: 'Elite Collector' })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Create an account' })).toHaveAttribute('href', '/register');
    expect(screen.getByText('Spend $1,200.00 in 12 months')).toBeInTheDocument();
    expect(screen.getByText('1,000 points take $5.00 off your order, before tax. Points can pay up to 50% of the items in your bag.')).toBeInTheDocument();
    expect(screen.getAllByText('Free standard and express delivery on every order')).toHaveLength(1);
  });
});
