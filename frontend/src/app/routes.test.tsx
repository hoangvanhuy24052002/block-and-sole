import { QueryClientProvider } from '@tanstack/react-query';
import { render, screen } from '@testing-library/react';
import { createMemoryRouter } from 'react-router';
import { RouterProvider } from 'react-router/dom';
import { describe, expect, it, vi } from 'vitest';
import { createQueryClient } from './queryClient';
import { routes } from './router';

const SITE = {
  storeName: 'Block & Sole',
  slogan: 'THE CULTURE. THE COMFORT. THE SOLE.',
  announcement: 'Free standard shipping on orders of $99 or more',
  supportEmail: 'support@blockandsole.ca',
  country: 'CA',
  currency: 'CAD',
};

function renderAt(path: string) {
  const router = createMemoryRouter(routes, { initialEntries: [path] });
  render(
    <QueryClientProvider client={createQueryClient()}>
      <RouterProvider router={router} />
    </QueryClientProvider>,
  );
}

describe('storefront shell', () => {
  it('shows the announcement and support email from the API', async () => {
    vi.spyOn(globalThis, 'fetch').mockImplementation(async () =>
      new Response(JSON.stringify(SITE), { status: 200, headers: { 'Content-Type': 'application/json' } }),
    );
    renderAt('/');
    expect(await screen.findByText(SITE.announcement)).toBeInTheDocument();
    expect(await screen.findByRole('link', { name: SITE.supportEmail })).toHaveAttribute('href', `mailto:${SITE.supportEmail}`);
    expect(screen.getByRole('heading', { level: 1 })).toHaveTextContent("Step into what's next.");
    expect(screen.getByRole('link', { name: 'Skip to main content' })).toHaveAttribute('href', '#main');
    expect(document.title).toBe('Sneakers and footwear for Canada | Block & Sole');
  });

  it('hides the announcement bar when the setting is empty', async () => {
    vi.spyOn(globalThis, 'fetch').mockImplementation(async () =>
      new Response(JSON.stringify({ ...SITE, announcement: undefined }), {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      }),
    );
    renderAt('/');
    await screen.findByRole('link', { name: SITE.supportEmail });
    expect(screen.queryByText(SITE.announcement)).not.toBeInTheDocument();
  });

  it('keeps the page usable when the API is down', async () => {
    vi.spyOn(globalThis, 'fetch').mockRejectedValue(new TypeError('Failed to fetch'));
    renderAt('/');
    expect(screen.getByRole('heading', { level: 1 })).toBeInTheDocument();
    expect(await screen.findByText('Store details are temporarily unavailable.', {}, { timeout: 5000 })).toBeInTheDocument();
  });

  it('renders the 404 page for unknown routes', async () => {
    vi.spyOn(globalThis, 'fetch').mockImplementation(async () =>
      new Response(JSON.stringify(SITE), { status: 200, headers: { 'Content-Type': 'application/json' } }),
    );
    renderAt('/no-such-page');
    expect(await screen.findByRole('heading', { name: 'Page not found' })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Back to homepage' })).toHaveAttribute('href', '/');
  });
});

describe('homepage', () => {
  it('shows the three brand pillars from the locale file', async () => {
    vi.spyOn(globalThis, 'fetch').mockImplementation(async () =>
      new Response(JSON.stringify(SITE), { status: 200, headers: { 'Content-Type': 'application/json' } }),
    );
    renderAt('/');
    expect(screen.getByRole('heading', { level: 2, name: 'Built on the block.' })).toBeInTheDocument();
    for (const name of ['The culture', 'The comfort', 'The sole']) {
      expect(screen.getByRole('heading', { level: 3, name })).toBeInTheDocument();
    }
  });
});
