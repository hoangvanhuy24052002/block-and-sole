import { QueryClientProvider } from '@tanstack/react-query';
import { act, render, renderHook, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { createMemoryRouter } from 'react-router';
import { RouterProvider } from 'react-router/dom';
import { describe, expect, it } from 'vitest';
import { createQueryClient } from '@/app/queryClient';
import { routes } from '@/app/router';
import { ANONYMOUS, AVAILABILITY, NAVIGATION, PRODUCT, SITE, mockApi, signedIn } from '@/test/apiMock';
import { useDeleteReview } from './queries';
import type { ReviewPage } from './types';

const SHELL = { '/site': SITE, '/navigation': NAVIGATION, '/search/popular': { searches: [] }, '/size-chart': { rows: [] },
  '/products/test-runner': PRODUCT, '/products/test-runner/availability': AVAILABILITY };

const REVIEWS: ReviewPage = {
  summary: { average: 3.5, count: 2, distribution: [
    { stars: 5, count: 1 }, { stars: 4, count: 0 }, { stars: 3, count: 0 }, { stars: 2, count: 1 }, { stars: 1, count: 0 }],
  fit: { small: 1, trueToSize: 1, large: 0 } },
  items: [
    { id: 1, rating: 5, title: 'Great pair', body: 'Comfortable all day.', fit: 'TRUE', size: '10', author: 'Jordan P.',
      verifiedPurchase: true, demo: false, helpfulCount: 3, votedHelpful: false, mine: false, createdAt: '2026-12-01T10:00:00Z',
      edited: false, photos: [] },
    { id: 2, rating: 2, title: 'Runs narrow', body: 'Had to size up.', fit: 'SMALL', author: 'Demo shopper',
      verifiedPurchase: false, demo: true, helpfulCount: 0, votedHelpful: false, mine: false, createdAt: '2026-11-20T10:00:00Z',
      edited: false, photos: [] },
  ],
  page: 1, pageSize: 10, total: 2, canWrite: true,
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

describe('reviews', () => {
  it('shows the rating summary, fit, labels and asks guests to sign in', async () => {
    mockApi({ ...SHELL, '/auth/session': ANONYMOUS, '/products/test-runner/reviews': REVIEWS });
    renderAt('/products/test-runner');
    const section = (await screen.findByRole('heading', { name: 'Reviews', level: 2 })).closest('section');
    if (!section) throw new Error('no section');
    const s = within(section);
    expect(await s.findByText('3.5')).toBeInTheDocument();
    expect(s.getByText('2 reviews', { selector: 'span' })).toBeInTheDocument();
    expect(s.getByText('Verified purchase')).toBeInTheDocument();
    expect(s.getByText('Demo review')).toBeInTheDocument();
    expect(s.getByText('Runs narrow')).toBeInTheDocument(); // low ratings are shown too
    expect(s.getByRole('link', { name: 'Sign in' })).toHaveAttribute('href', expect.stringContaining('next='));
    expect(s.queryByRole('button', { name: 'Write a review' })).not.toBeInTheDocument();
  });

  it('filters by star rating from the breakdown', async () => {
    const calls = mockApi({ ...SHELL, '/auth/session': ANONYMOUS, '/products/test-runner/reviews': REVIEWS });
    renderAt('/products/test-runner');
    const user = userEvent.setup();
    await user.click(await screen.findByRole('button', { name: /Show 2-star reviews/ }));
    expect(calls.some((c) => c.pathname.endsWith('/reviews') && c.searchParams.get('rating') === '2')).toBe(true);
    expect(screen.getByRole('button', { name: /Show 2-star reviews/ })).toHaveAttribute('aria-pressed', 'true');
  });

  it('checks the review form before sending it', async () => {
    const calls = mockApi({ ...SHELL, '/auth/session': signedIn({ permissions: ['account.manage', 'review.write'] }),
      '/products/test-runner/reviews': REVIEWS });
    renderAt('/products/test-runner');
    const user = userEvent.setup();
    await user.click(await screen.findByRole('button', { name: 'Write a review' }));
    const dialog = await screen.findByRole('dialog', { name: 'Write a review' });
    await user.click(within(dialog).getByRole('button', { name: 'Post review' }));
    expect(within(dialog).getByText('Choose a rating from 1 to 5 stars.')).toBeInTheDocument();
    expect(within(dialog).getByText('Write at least 10 characters.')).toBeInTheDocument();
    expect(calls.filter((c) => c.pathname.endsWith('/reviews')).length).toBe(1); // only the first GET
    await user.click(within(dialog).getByRole('radio', { name: '4 stars' }));
    expect(within(dialog).getByRole('radio', { name: '4 stars' })).toBeChecked();
  });
});

describe('deleting a review', () => {
  it('takes it off the customer’s own list too', async () => {
    mockApi({ '/reviews/5': {} });
    const client = createQueryClient();
    client.setQueryData(['account', 'reviews'], []);
    const { result } = renderHook(() => useDeleteReview('test-runner'), {
      wrapper: ({ children }) => <QueryClientProvider client={client}>{children}</QueryClientProvider>,
    });
    await act(() => result.current.mutateAsync(5));
    expect(client.getQueryState(['account', 'reviews'])?.isInvalidated).toBe(true);
  });
});
