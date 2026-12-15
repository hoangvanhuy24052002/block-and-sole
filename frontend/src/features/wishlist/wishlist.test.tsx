import { QueryClientProvider } from '@tanstack/react-query';
import { render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { createMemoryRouter } from 'react-router';
import { RouterProvider } from 'react-router/dom';
import { describe, expect, it } from 'vitest';
import { createQueryClient } from '@/app/queryClient';
import { routes } from '@/app/router';
import { ANONYMOUS, AVAILABILITY, IMAGE, NAVIGATION, PRODUCT, SITE, mockApi, signedIn } from '@/test/apiMock';
import type { WishlistItem, WishlistView } from './types';

const SHELL = { '/site': SITE, '/navigation': NAVIGATION, '/search/popular': { searches: [] }, '/size-chart': { rows: [] } };
const SAVED_SIZE_9 = { items: [{ id: 3, slug: 'test-runner', name: 'Test Runner', brand: 'Northline', colourway: 'Black/White',
  styleCode: 'NOR-1001-100', sku: 'S-9', size: '9', price: 120, regularPrice: 120, discountPercent: 0, currency: 'CAD',
  state: 'AVAILABLE', addedAt: '2026-12-01T10:00:00Z' }], limit: 100 };
const PRODUCT_ROUTES = { '/products/test-runner': PRODUCT, '/products/test-runner/availability': AVAILABILITY };
const CUSTOMER = signedIn({ permissions: ['account.manage', 'wishlist.manage'] });

function item(overrides: Partial<WishlistItem> = {}): WishlistItem {
  return {
    id: 1, slug: 'test-runner', name: 'Test Runner', brand: 'Northline', colourway: 'Black/White',
    styleCode: 'NOR-1001-100', price: 120, regularPrice: 120, discountPercent: 0, currency: 'CAD',
    state: 'AVAILABLE', image: IMAGE, addedAt: '2026-12-01T10:00:00Z', ...overrides,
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

describe('wishlist', () => {
  it('sends visitors to sign in and remembers what to save', async () => {
    mockApi({ ...SHELL, ...PRODUCT_ROUTES, '/auth/session': ANONYMOUS });
    const router = renderAt('/products/test-runner');
    const user = userEvent.setup();
    await user.click(await screen.findByRole('radio', { name: /^9/ }));
    await user.click(screen.getByRole('button', { name: 'Save this size to wishlist' }));
    expect(router.state.location.pathname).toBe('/sign-in');
    const next = new URLSearchParams(router.state.location.search).get('next');
    expect(next).toBe('/products/test-runner?colour=NOR-1001-100&wish=1&size=S-9');
  });

  it('saves the colour for a signed-in customer and shows it as saved', async () => {
    let view: WishlistView = { items: [], limit: 100 };
    const calls = mockApi({
      ...SHELL, ...PRODUCT_ROUTES,
      '/auth/session': CUSTOMER,
      '/wishlist': () => view,
      '/wishlist/items': () => {
        view = { items: [item()], limit: 100 };
        return view;
      },
    });
    renderAt('/products/test-runner');
    const user = userEvent.setup();
    const save = await screen.findByRole('button', { name: 'Save to wishlist' });
    expect(save).toHaveAttribute('aria-pressed', 'false');
    await user.click(save);
    expect(await screen.findByRole('button', { name: 'Saved to wishlist' })).toHaveAttribute('aria-pressed', 'true');
    expect(calls.some((c) => c.pathname === '/api/v1/wishlist/items')).toBe(true);
  });

  it('saves the pending item after sign-in and tidies the address', async () => {
    const calls = mockApi({
      ...SHELL, ...PRODUCT_ROUTES,
      '/auth/session': CUSTOMER,
      '/wishlist': { items: [], limit: 100 },
      '/wishlist/items': SAVED_SIZE_9,
    });
    const router = renderAt('/products/test-runner?colour=NOR-1001-100&wish=1&size=S-9');
    // The saved size is shown as saved once the visitor picks it again.
    const user = userEvent.setup();
    await user.click(await screen.findByRole('radio', { name: /^9/ }));
    expect(await screen.findByRole('button', { name: 'Saved to wishlist' })).toBeInTheDocument();
    expect(calls.filter((c) => c.pathname === '/api/v1/wishlist/items')).toHaveLength(1);
    expect(router.state.location.search).toBe('?colour=NOR-1001-100');
  });

  it('is hidden for accounts that cannot keep a wishlist', async () => {
    mockApi({ ...SHELL, ...PRODUCT_ROUTES, '/auth/session': signedIn({ permissions: ['stock.view'], mfa: 'VERIFIED' }) });
    renderAt('/products/test-runner');
    expect(await screen.findByRole('heading', { level: 1, name: 'Test Runner' })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /wishlist/i })).not.toBeInTheDocument();
  });

  it('lists saved items with their state and removes them', async () => {
    let view: WishlistView = {
      items: [
        item({ id: 1, size: '10', sku: 'S-10', state: 'SIZE_SOLD_OUT' }),
        item({ id: 2, name: 'Old Court', slug: undefined, price: undefined, regularPrice: undefined, state: 'UNAVAILABLE', image: undefined }),
      ],
      limit: 100,
    };
    mockApi({
      ...SHELL,
      '/auth/session': CUSTOMER,
      '/wishlist': () => view,
      '/wishlist/items/1': () => {
        view = { ...view, items: view.items.filter((i) => i.id !== 1) };
        return new Response(null, { status: 204 });
      },
    });
    renderAt('/account/wishlist');
    const user = userEvent.setup();
    expect(await screen.findByRole('heading', { level: 1, name: 'Wishlist' })).toBeInTheDocument();
    const first = (await screen.findByText('Size sold out')).closest('li');
    expect(first).not.toBeNull();
    expect(within(first as HTMLElement).getByRole('link', { name: 'Test Runner' }))
      .toHaveAttribute('href', '/products/test-runner?colour=NOR-1001-100');
    expect(screen.getByText('No longer available')).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'Old Court' })).not.toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Remove Northline Test Runner from wishlist' }));
    await waitFor(() => expect(screen.queryByText('Size sold out')).not.toBeInTheDocument());
    expect(screen.getByText('No longer available')).toBeInTheDocument();
  });

  it('shows an empty state with a way to keep shopping', async () => {
    mockApi({ ...SHELL, '/auth/session': CUSTOMER, '/wishlist': { items: [], limit: 100 } });
    renderAt('/account/wishlist');
    expect(await screen.findByRole('heading', { name: 'Nothing saved yet' })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Browse new arrivals' })).toHaveAttribute('href', '/new-arrivals');
  });
});
