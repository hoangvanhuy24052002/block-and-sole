import { QueryClientProvider } from '@tanstack/react-query';
import { render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { createMemoryRouter } from 'react-router';
import { RouterProvider } from 'react-router/dom';
import { beforeEach, describe, expect, it } from 'vitest';
import { createQueryClient } from '@/app/queryClient';
import { routes } from '@/app/router';
import { ANONYMOUS, AVAILABILITY, IMAGE, NAVIGATION, PRODUCT, SITE, mockApi, problem } from '@/test/apiMock';
import { useToasts } from '@/components/ui/toast-store';
import { useBagDrawer } from './drawerStore';
import type { CartLine, CartView } from './types';

const SHELL = { '/site': SITE, '/navigation': NAVIGATION, '/search/popular': { searches: [] }, '/size-chart': { rows: [] },
  '/auth/session': ANONYMOUS };
const PRODUCT_ROUTES = { '/products/test-runner': PRODUCT, '/products/test-runner/availability': AVAILABILITY };
const EMPTY: CartView = { items: [], savedForLater: [], itemCount: 0, subtotal: 0, savings: 0, currency: 'CAD',
  readyForCheckout: false, maxQuantity: 10, maxLines: 50, discount: 0, couponDiscount: 0, shipping: 0, shippingDiscount: 0,
  freeShippingRemaining: 99, estimatedTotal: 0 };

function line(overrides: Partial<CartLine> = {}): CartLine {
  return {
    id: 1, sku: 'S-9', size: '9', sizeSystem: 'US_M', width: 'STANDARD', slug: 'test-runner', name: 'Test Runner',
    brand: 'Northline', colourway: 'Black/White', styleCode: 'NOR-1001-100', image: IMAGE, unitPrice: 120,
    regularPrice: 120, discountPercent: 0, priceSeen: 120, lineTotal: 120, quantity: 1, maxQuantity: 10,
    state: 'AVAILABLE', savedForLater: false, ...overrides,
  };
}

function bag(items: CartLine[], overrides: Partial<CartView> = {}): CartView {
  const active = items.filter((l) => !l.savedForLater);
  return {
    ...EMPTY,
    items: active,
    savedForLater: items.filter((l) => l.savedForLater),
    itemCount: active.reduce((n, l) => n + l.quantity, 0),
    subtotal: active.reduce((n, l) => n + (l.lineTotal ?? 0), 0),
    readyForCheckout: active.length > 0 && active.every((l) => l.state === 'AVAILABLE'),
    ...overrides,
  };
}

function renderAt(path: string) {
  const router = createMemoryRouter(routes, { initialEntries: [path] });
  render(
    <QueryClientProvider client={createQueryClient()}>
      <RouterProvider router={router} />
    </QueryClientProvider>,
  );
  return router;
}

describe('bag', () => {
  beforeEach(() => useBagDrawer.setState({ addedSku: null }));

  it('asks for a size first, then adds to the bag and opens the drawer', async () => {
    let view = EMPTY;
    const calls = mockApi({
      ...SHELL, ...PRODUCT_ROUTES,
      '/cart': () => view,
      '/cart/items': () => {
        view = bag([line({ quantity: 2, lineTotal: 240 })]);
        return view;
      },
    });
    renderAt('/products/test-runner');
    const user = userEvent.setup();
    expect(await screen.findByRole('link', { name: 'Bag, 0 items' })).toHaveAttribute('href', '/bag');

    await user.click(await screen.findByRole('button', { name: 'Select size' }));
    expect(screen.getByText('Choose a size to add it to your bag.')).toBeInTheDocument();
    expect(calls.some((c) => c.pathname === '/api/v1/cart/items')).toBe(false);

    await user.click(screen.getByRole('radio', { name: /^9/ }));
    await user.selectOptions(screen.getByRole('combobox', { name: 'Quantity' }), '2');
    await user.click(screen.getByRole('button', { name: 'Add to bag' }));

    const drawer = await screen.findByRole('dialog', { name: 'Added to your bag' });
    expect(within(drawer).getByText('Quantity 2')).toBeInTheDocument();
    expect(within(drawer).getByText('Subtotal (2 items)')).toBeInTheDocument();
    expect(within(drawer).getByRole('link', { name: 'View bag (2 items)' })).toHaveAttribute('href', '/bag');
    expect(screen.getByRole('link', { name: 'Bag, 2 items', hidden: true })).toBeInTheDocument();
  });

  it('shows the stock problem in its own words', async () => {
    mockApi({
      ...SHELL, ...PRODUCT_ROUTES,
      '/cart': EMPTY,
      '/cart/items': () => problem(409, 'OUT_OF_STOCK', 'Only 1 left in this size.'),
    });
    renderAt('/products/test-runner');
    const user = userEvent.setup();
    await user.click(await screen.findByRole('radio', { name: /^9/ }));
    await user.click(screen.getByRole('button', { name: 'Add to bag' }));
    await waitFor(() => expect(useToasts.getState().toasts.map((t) => t.message)).toContain('There aren’t enough left in this size.'));
    expect(screen.queryByRole('dialog', { name: 'Added to your bag' })).not.toBeInTheDocument();
  });

  it('lists lines with totals and explains price and stock changes', async () => {
    mockApi({
      ...SHELL,
      '/cart': bag([
        line({ id: 1, quantity: 2, unitPrice: 99.99, priceSeen: 120, lineTotal: 199.98, regularPrice: 120 }),
        line({ id: 2, sku: 'S-10', size: '10', quantity: 3, maxQuantity: 1, state: 'NOT_ENOUGH_STOCK', lineTotal: 360 }),
        line({ id: 3, sku: 'S-11', size: '11', slug: undefined, unitPrice: undefined, regularPrice: undefined,
          lineTotal: undefined, image: undefined, state: 'UNAVAILABLE' }),
      ], { savings: 40.02 }),
    });
    renderAt('/bag');
    expect(await screen.findByRole('heading', { level: 1, name: 'Bag' })).toBeInTheDocument();
    // The heading shows while the bag loads (the page is in the first download, D121): wait for the lines.
    expect(await screen.findByText('Price dropped from $120.00 to $99.99 since you added it.')).toBeInTheDocument();
    expect(screen.getByText('Only 1 left. Lower the quantity to continue.')).toBeInTheDocument();
    expect(screen.getByText('No longer available. Remove it from your bag.')).toBeInTheDocument();
    expect(screen.getByText('Some items need your attention before you can check out.')).toBeInTheDocument();
    const summary = screen.getByRole('complementary', { name: 'Summary' });
    expect(within(summary).getByText('Subtotal (6 items)')).toBeInTheDocument();
    expect(within(summary).getByText('$559.98')).toBeInTheDocument();
    expect(within(summary).getByText('−$40.02')).toBeInTheDocument();
    // A product no longer sold has no link and cannot be edited.
    expect(screen.getAllByRole('button', { name: 'Edit colour or size of Northline Test Runner' })).toHaveLength(2);
    expect(screen.getAllByRole('link', { name: 'Test Runner' })).toHaveLength(2);
    // Checkout waits until every line is fixed.
    expect(screen.getByRole('button', { name: 'Checkout' })).toBeDisabled();
  });

  it('changes quantity, saves for later and removes lines', async () => {
    let view = bag([line({ id: 1 }), line({ id: 2, sku: 'S-10', size: '10' })]);
    const calls = mockApi({
      ...SHELL,
      '/cart': () => view,
      '/cart/items/1': () => {
        view = bag([line({ id: 1, quantity: 3, lineTotal: 360 }), line({ id: 2, sku: 'S-10', size: '10' })]);
        return view;
      },
      '/cart/items/2': () => {
        view = bag([line({ id: 1, quantity: 3, lineTotal: 360 }), line({ id: 2, sku: 'S-10', size: '10', savedForLater: true })]);
        return view;
      },
    });
    renderAt('/bag');
    const user = userEvent.setup();
    await screen.findByRole('heading', { level: 1, name: 'Bag' });
    const quantities = await screen.findAllByRole('combobox', { name: /^Qty for/ });
    const first = quantities[0];
    if (!first) throw new Error('quantity select missing');
    await user.selectOptions(first, '3');
    expect(await screen.findByText('4 items')).toBeInTheDocument();

    const second = screen.getAllByRole('listitem').find((li) => within(li).queryByText(/Size 10/));
    if (!second) throw new Error('size 10 line missing');
    await user.click(within(second).getByRole('button', { name: 'Save for later' }));
    expect(await screen.findByRole('heading', { name: 'Saved for later (1)' })).toBeInTheDocument();
    expect(screen.getByText('3 items')).toBeInTheDocument();
    expect(calls.filter((c) => c.pathname.startsWith('/api/v1/cart/items/')).length).toBe(2);
  });

  it('shows the combined-bag notice until dismissed, and an empty bag', async () => {
    let view = bag([], { notice: 'MERGE_CAPPED' });
    mockApi({
      ...SHELL,
      '/cart': () => view,
      '/cart/notice/dismiss': () => {
        view = EMPTY;
        return view;
      },
    });
    renderAt('/bag');
    const user = userEvent.setup();
    expect(await screen.findByText(/lowered to the limit of 10 per size/)).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: 'Your bag is empty' })).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Dismiss message' }));
    expect(await screen.findByRole('link', { name: 'Shop new arrivals' })).toBeInTheDocument();
    expect(screen.queryByText(/lowered to the limit/)).not.toBeInTheDocument();
  });

  it('applies a promo code, explains a refused one, and estimates tax for a province', async () => {
    localStorage.clear();
    const base = bag([line()], { shipping: 0, freeShippingRemaining: 0, estimatedTotal: 120 });
    let view = base;
    let tries = 0;
    const calls = mockApi({
      ...SHELL,
      '/cart': () => view,
      '/cart/coupon': () => {
        tries += 1;
        if (tries === 1) return problem(422, 'COUPON_REJECTED', 'This code has expired.');
        view = { ...base, coupon: { code: 'WELCOME10', description: '10% off your order' }, discount: 12, couponDiscount: 12, estimatedTotal: 108 };
        return view;
      },
      '/cart/estimate': (url: URL) => ({
        province: url.searchParams.get('province'), delivery: 'STANDARD', subtotal: 120, discount: 12, shipping: 0,
        shippingDiscount: 0, taxes: [{ type: 'HST', rate: 0.13, amount: 14.04 }], tax: 14.04, total: 122.04,
        freeShippingRemaining: 0,
      }),
    });
    renderAt('/bag');
    const user = userEvent.setup();
    const summary = await screen.findByRole('complementary', { name: 'Summary' });
    expect(within(summary).getByText('Total before tax')).toBeInTheDocument();

    await user.click(within(summary).getByRole('button', { name: 'Apply' }));
    expect(within(summary).getByText('Enter a promo code.')).toBeInTheDocument();
    await user.type(within(summary).getByRole('textbox', { name: 'Promo code' }), 'old');
    await user.click(within(summary).getByRole('button', { name: 'Apply' }));
    expect(await within(summary).findByText('This code has expired.')).toBeInTheDocument();
    await user.click(within(summary).getByRole('button', { name: 'Apply' }));
    expect(await within(summary).findByText('Promo code WELCOME10')).toBeInTheDocument();
    expect(within(summary).getByText('−$12.00')).toBeInTheDocument();

    await user.selectOptions(within(summary).getByRole('combobox', { name: /Estimate tax for/ }), 'ON');
    expect(await within(summary).findByText('HST (13%)')).toBeInTheDocument();
    expect(within(summary).getByText('Estimated total')).toBeInTheDocument();
    expect(within(summary).getByText('$122.04')).toBeInTheDocument();
    expect(calls.some((c) => c.pathname === '/api/v1/cart/estimate' && c.searchParams.get('province') === 'ON')).toBe(true);
    expect(localStorage.getItem('bs.estimateProvince')).toBe('ON');
  });

  it('shows the automatic promotion apart from the code, and why a code lost to it', async () => {
    mockApi({
      ...SHELL,
      '/cart': bag([line()], {
        promotion: { name: 'Spring running event', discount: 24 }, discount: 24, couponDiscount: 0, estimatedTotal: 96,
        coupon: { code: 'WELCOME10', description: '10% off your order', problem: 'BETTER_OFFER' },
      }),
    });
    renderAt('/bag');
    const summary = await screen.findByRole('complementary', { name: 'Summary' });
    expect(within(summary).getByText('Offer: Spring running event')).toBeInTheDocument();
    expect(within(summary).getByText('−$24.00')).toBeInTheDocument();
    expect(within(summary).queryByText('Promo code WELCOME10')).not.toBeInTheDocument();
    expect(within(summary).getByText(/already gets a better offer/)).toBeInTheDocument();
  });

  it('says why a code on the bag gives nothing right now', async () => {
    mockApi({
      ...SHELL,
      '/cart': bag([line()], { coupon: { code: 'SAVE20', description: '$20 off', problem: 'MIN_SPEND', amount: 30 },
        freeShippingRemaining: 0 }),
    });
    renderAt('/bag');
    expect(await screen.findByText('Spend $30.00 more to use this code.')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Remove promo code SAVE20' })).toBeInTheDocument();
  });
});
