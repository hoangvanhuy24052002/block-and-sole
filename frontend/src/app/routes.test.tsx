import { QueryClientProvider } from '@tanstack/react-query';
import { render, screen } from '@testing-library/react';
import { createMemoryRouter } from 'react-router';
import { RouterProvider } from 'react-router/dom';
import { describe, expect, it, vi } from 'vitest';
import { HOME, NAVIGATION, SITE, mockApi } from '@/test/apiMock';
import { createQueryClient } from './queryClient';
import { routes } from './router';

function renderAt(path: string) {
  const router = createMemoryRouter(routes, { initialEntries: [path] });
  render(
    <QueryClientProvider client={createQueryClient()}>
      <RouterProvider router={router} />
    </QueryClientProvider>,
  );
  return router;
}

const BASE = {
  '/site': SITE,
  '/navigation': NAVIGATION,
  '/content/home': HOME,
  '/search/popular': { searches: [] },
  '/auth/session': { authenticated: false },
};

describe('storefront shell', () => {
  it('shows the announcement, support email and homepage content from the API', async () => {
    mockApi(BASE);
    renderAt('/');
    expect(await screen.findByText(SITE.announcement)).toBeInTheDocument();
    expect(await screen.findByRole('link', { name: SITE.supportEmail })).toHaveAttribute('href', `mailto:${SITE.supportEmail}`);
    expect(await screen.findByRole('heading', { level: 1 })).toHaveTextContent('Step into what’s next.');
    expect(screen.getByRole('link', { name: 'Shop new' })).toHaveAttribute('href', '/new-arrivals');
    expect(await screen.findByRole('link', { name: /Northline Test Runner/ })).toHaveAttribute('href', '/products/test-runner?colour=NOR-1001-100');
    expect(screen.getByRole('link', { name: 'Skip to main content' })).toHaveAttribute('href', '#main');
    expect(document.title).toBe('Sneakers and footwear for Canada | Block & Sole');
  });

  it('builds the main menu from the navigation API', async () => {
    mockApi(BASE);
    renderAt('/');
    const men = await screen.findByRole('button', { name: 'Men' });
    expect(men).toHaveAttribute('aria-expanded', 'false');
    men.click();
    expect(await screen.findByRole('link', { name: 'Running' })).toHaveAttribute('href', '/men/running');
    expect(screen.getByRole('link', { name: 'Sale' })).toHaveAttribute('href', '/sale');
  });

  it('hides the announcement bar when the setting is empty', async () => {
    mockApi({ ...BASE, '/site': { ...SITE, announcement: undefined } });
    renderAt('/');
    await screen.findByRole('link', { name: SITE.supportEmail });
    expect(screen.queryByText(SITE.announcement)).not.toBeInTheDocument();
  });

  it('shows a retry state, not a blank page, when the API is down', async () => {
    vi.spyOn(globalThis, 'fetch').mockRejectedValue(new TypeError('Failed to fetch'));
    renderAt('/');
    expect(screen.getByRole('link', { name: 'Skip to main content' })).toBeInTheDocument();
    expect(await screen.findByText('Store details are temporarily unavailable.', {}, { timeout: 5000 })).toBeInTheDocument();
    expect(await screen.findByRole('button', { name: /try again/i }, { timeout: 5000 })).toBeInTheDocument();
  });

  it('renders the 404 page for unknown routes', async () => {
    mockApi(BASE);
    renderAt('/no-such-page/at/all');
    expect(await screen.findByRole('heading', { name: 'Page not found' })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Back to homepage' })).toHaveAttribute('href', '/');
  });

  it('renders the 404 page when the API does not know the category', async () => {
    mockApi(BASE);
    renderAt('/not-a-department');
    expect(await screen.findByRole('heading', { name: 'Page not found' })).toBeInTheDocument();
  });
});
