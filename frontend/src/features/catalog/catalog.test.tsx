import { QueryClientProvider } from '@tanstack/react-query';
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { createMemoryRouter } from 'react-router';
import { RouterProvider } from 'react-router/dom';
import { beforeEach, describe, expect, it } from 'vitest';
import { createQueryClient } from '@/app/queryClient';
import { routes } from '@/app/router';
import { AVAILABILITY, NAVIGATION, PRODUCT, SITE, card, listPage, mockApi } from '@/test/apiMock';

function renderAt(path: string) {
  const router = createMemoryRouter(routes, { initialEntries: [path] });
  render(
    <QueryClientProvider client={createQueryClient()}>
      <RouterProvider router={router} />
    </QueryClientProvider>,
  );
  return router;
}

const BASE = { '/site': SITE, '/navigation': NAVIGATION, '/search/popular': { searches: [] }, '/size-chart': { rows: [] } };

beforeEach(() => localStorage.clear());

describe('product list', () => {
  it('sends filters to the API, shows chips and clears them', async () => {
    const calls = mockApi({ ...BASE, '/products': () => listPage() });
    const router = renderAt('/men/running');

    expect(await screen.findByRole('heading', { level: 1, name: "Men's Running" })).toBeInTheDocument();
    expect(screen.getByText('1 product')).toBeInTheDocument();
    expect(calls.some((u) => u.pathname === '/api/v1/products' && u.searchParams.get('category') === 'men/running')).toBe(true);

    fireEvent.click(screen.getByRole('button', { name: /filter/i }));
    fireEvent.click(await screen.findByRole('button', { name: /black/i, pressed: false }));
    await waitFor(() => expect(router.state.location.search).toBe('?colour=black'));
    await waitFor(() => expect(calls.some((u) => u.searchParams.get('colour') === 'black')).toBe(true));

    const chips = screen.getByRole('list', { name: 'Active filters' });
    expect(within(chips).getByRole('button', { name: 'Remove filter: Black' })).toBeInTheDocument();
    fireEvent.click(within(chips).getByRole('button', { name: 'Clear all' }));
    await waitFor(() => expect(router.state.location.search).toBe(''));
  });

  it('loads the next page and keeps it in the URL', async () => {
    mockApi({
      ...BASE,
      '/products': (url: URL) =>
        url.searchParams.get('page') === '2'
          ? listPage({ items: [card({ slug: 'second-shoe', name: 'Second Shoe' })], total: 2, page: 2 })
          : listPage({ total: 2 }),
    });
    const router = renderAt('/new-arrivals');
    fireEvent.click(await screen.findByRole('button', { name: 'Load more' }));
    expect(await screen.findByRole('link', { name: /Second Shoe/ })).toBeInTheDocument();
    expect(router.state.location.search).toBe('?page=2');
    expect(screen.getByText('Showing 2 of 2')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Load more' })).not.toBeInTheDocument();
  });

  it('offers a spelling fix and popular searches when nothing matches', async () => {
    mockApi({
      ...BASE,
      '/search': listPage({
        items: [],
        total: 0,
        heading: { title: 'Results for “runnr”', breadcrumbs: [] },
        search: { query: 'runnr', didYouMean: 'runner', popular: ['trail'] },
      }),
    });
    renderAt('/search?q=runnr');
    expect(await screen.findByRole('link', { name: 'runner' })).toHaveAttribute('href', '/search?q=runner');
    expect(screen.getByRole('link', { name: 'trail' })).toHaveAttribute('href', '/search?q=trail');
    expect(screen.getByRole('heading', { name: 'No results for “runnr”' })).toBeInTheDocument();
  });

  it('shows a clear message for an invalid filter link', async () => {
    mockApi({ ...BASE });
    const original = globalThis.fetch;
    globalThis.fetch = async (input, init) => {
      const url = new URL(typeof input === 'string' ? input : input instanceof URL ? input.href : input.url, 'http://localhost');
      if (url.pathname === '/api/v1/products') {
        return new Response(JSON.stringify({ title: 'Invalid request', status: 400, code: 'VALIDATION_FAILED' }), {
          status: 400,
          headers: { 'Content-Type': 'application/problem+json' },
        });
      }
      return original(input, init);
    };
    renderAt('/men?colour=plaid');
    expect(await screen.findByText('Some filters in this link are not valid.')).toBeInTheDocument();
  });
});

describe('product page', () => {
  it('shows live stock: crossed-out sold-out sizes and "only N left" when true', async () => {
    mockApi({ ...BASE, '/products/test-runner': PRODUCT, '/products/test-runner/availability': AVAILABILITY });
    renderAt('/products/test-runner');

    expect(await screen.findByRole('heading', { level: 1, name: 'Test Runner' })).toBeInTheDocument();
    expect(screen.getAllByText('Illustrative image').length).toBeGreaterThan(0);
    expect(screen.getByText(SITE.deliveryNote)).toBeInTheDocument();

    expect(await screen.findByRole('radio', { name: '11, Sold out' })).toBeInTheDocument();
    expect(screen.getByRole('radio', { name: '10' })).toBeInTheDocument();
    fireEvent.click(screen.getByRole('radio', { name: '10' }));
    expect(await screen.findByText('Only 2 left')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('radio', { name: '9' }));
    expect(screen.queryByText(/Only \d+ left/)).not.toBeInTheDocument();
    expect(screen.getByText('In stock')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('radio', { name: '11, Sold out' }));
    expect(screen.getByText('This size is sold out online.')).toBeInTheDocument();
  });

  it('remembers the product as recently viewed', async () => {
    mockApi({ ...BASE, '/products/test-runner': PRODUCT, '/products/test-runner/availability': AVAILABILITY });
    renderAt('/products/test-runner');
    await screen.findByRole('heading', { level: 1, name: 'Test Runner' });
    await waitFor(() => expect(localStorage.getItem('bs.recentlyViewed')).toContain('test-runner'));
  });

  it('moves through the gallery with the arrows', async () => {
    mockApi({ ...BASE, '/products/test-runner': PRODUCT, '/products/test-runner/availability': AVAILABILITY });
    renderAt('/products/test-runner');
    const gallery = await screen.findByRole('region', { name: 'Northline Test Runner images' });
    expect(within(gallery).getAllByText('Image 1 of 2')[0]).toBeInTheDocument();
    fireEvent.click(within(gallery).getAllByRole('button', { name: 'Next image' })[0] as HTMLElement);
    expect(within(gallery).getAllByText('Image 2 of 2')[0]).toBeInTheDocument();
  });
});
