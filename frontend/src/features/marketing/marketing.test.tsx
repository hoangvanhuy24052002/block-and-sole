import { QueryClientProvider } from '@tanstack/react-query';
import { render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { createMemoryRouter } from 'react-router';
import { RouterProvider } from 'react-router/dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { createQueryClient } from '@/app/queryClient';
import { routes } from '@/app/router';
import { useToasts } from '@/components/ui/toast-store';
import { ANONYMOUS, NAVIGATION, SITE, mockApi, problem, signedIn } from '@/test/apiMock';
import { storeTimeToIso } from '@/features/admin/campaigns/time';
import type { CampaignView } from '@/features/admin/campaigns/types';
import type { MarketingPreferences, UnsubscribeView } from './types';

const SHELL = { '/site': SITE, '/navigation': NAVIGATION, '/search/popular': { searches: [] } };

function renderAt(path: string) {
  const router = createMemoryRouter(routes, { initialEntries: [path] });
  render(
    <QueryClientProvider client={createQueryClient()}>
      <RouterProvider router={router} />
    </QueryClientProvider>,
  );
  return router;
}

/** The JSON bodies sent to a path, in order. */
function bodiesTo(path: string): unknown[] {
  return vi.mocked(fetch).mock.calls
    .filter(([input]) => String(input instanceof Request ? input.url : input).includes(path))
    .map(([, init]) => (init?.body ? JSON.parse(String(init.body)) : undefined));
}

beforeEach(() => {
  useToasts.setState({ toasts: [] });
  window.history.replaceState(null, '', '/');
});

describe('marketing email sign-up and leaving', () => {
  it('signs up from the footer and says a confirmation email is on its way', async () => {
    mockApi({ ...SHELL, '/auth/session': ANONYMOUS, '/email/subscribe': () => new Response(null, { status: 202 }) });
    renderAt('/help/faq');
    const form = await screen.findByRole('form', { name: 'Get our emails' });
    await userEvent.click(within(form).getByRole('button', { name: 'Sign up' }));
    expect(within(form).getByText('Enter an email address like name@example.com.')).toBeInTheDocument();
    await userEvent.type(within(form).getByLabelText('Your email for news and offers'), 'sam@example.com');
    await userEvent.click(within(form).getByRole('button', { name: 'Sign up' }));
    expect(await screen.findByText('Check your inbox')).toBeInTheDocument();
    expect(bodiesTo('/email/subscribe')).toEqual([{ email: 'sam@example.com' }]);
  });

  it('confirms a sign-up from the emailed link and clears the token from the address bar', async () => {
    mockApi({ ...SHELL, '/auth/session': ANONYMOUS, '/email/confirm': { topics: ['NEWS'] } });
    window.history.replaceState(null, '', '/newsletter/confirm#token=abcdefghijklmnopqrstuvwxyz012345');
    renderAt('/newsletter/confirm');
    expect(await screen.findByText("You're signed up.")).toBeInTheDocument();
    expect(screen.getByText("You'll get: News and offers.")).toBeInTheDocument();
    expect(window.location.hash).toBe('');
    expect(bodiesTo('/email/confirm')).toEqual([{ token: 'abcdefghijklmnopqrstuvwxyz012345' }]);
  });

  it('leaves the campaign topic or everything, only when the person presses the button', async () => {
    let view: UnsubscribeView = { email: 's•••@example.com', topics: ['NEWS', 'RELEASES'], campaignTopic: 'RELEASES' };
    mockApi({
      ...SHELL, '/auth/session': ANONYMOUS,
      '/email/unsubscribe/lookup': () => view,
      '/email/unsubscribe': () => { view = { ...view, topics: ['NEWS'] }; return view; },
    });
    window.history.replaceState(null, '', '/unsubscribe#key=KEY0123456789abcdefghijklmnop');
    renderAt('/unsubscribe');
    expect(await screen.findByText('Emails to s•••@example.com')).toBeInTheDocument();
    expect(bodiesTo('/email/unsubscribe').filter((b) => b && 'all' in (b as object))).toEqual([]);
    await userEvent.click(screen.getByRole('button', { name: 'Stop Release news' }));
    expect(await screen.findByText("Done. You won't get those emails any more.")).toBeInTheDocument();
    expect(bodiesTo('/email/unsubscribe').at(-1)).toEqual({ key: 'KEY0123456789abcdefghijklmnop', topic: 'RELEASES', all: false });
    expect(screen.getByRole('button', { name: 'Leave all marketing emails' })).toBeInTheDocument();
  });

  it('shows a clear message for a damaged unsubscribe link', async () => {
    mockApi({ ...SHELL, '/auth/session': ANONYMOUS });
    renderAt('/unsubscribe');
    expect(await screen.findByText("This link isn't valid")).toBeInTheDocument();
  });

  it('saves topics on the account page and explains an unconfirmed email', async () => {
    const prefs: MarketingPreferences = {
      email: 'avery@example.com', emailVerified: false,
      topics: [
        { topic: 'NEWS', label: 'News and offers', subscribed: true, waiting: false },
        { topic: 'RELEASES', label: 'Release news', subscribed: true, waiting: true },
        { topic: 'PRICE_DROPS', label: 'Price drops', subscribed: false, waiting: false },
      ],
    };
    mockApi({
      ...SHELL, '/auth/session': signedIn(), '/account/notification-preferences': [], '/account/marketing': prefs,
    });
    renderAt('/account/notifications/settings');
    expect(await screen.findByRole('heading', { name: 'Marketing emails' })).toBeInTheDocument();
    expect(await screen.findByText(/Confirm your email address \(avery@example.com\) first/)).toBeInTheDocument();
    expect(screen.getByText(/Waiting for you to confirm by email/)).toBeInTheDocument();
    expect(screen.getByRole('checkbox', { name: 'News and offers' })).toBeChecked();
    expect(screen.getByRole('checkbox', { name: 'Release news' })).not.toBeChecked();
    await userEvent.click(screen.getByRole('checkbox', { name: 'Price drops on wishlist items' }));
    await userEvent.click(screen.getByRole('button', { name: 'Save email choices' }));
    await vi.waitFor(() => expect(useToasts.getState().toasts.map((x) => x.message)).toContain('Email choices saved'));
    expect(bodiesTo('/account/marketing').at(-1)).toEqual({ topics: ['NEWS', 'PRICE_DROPS'] });
  });

  it('never pre-ticks the registration box and sends the choice', async () => {
    mockApi({ ...SHELL, '/auth/session': ANONYMOUS, '/auth/register': () => new Response(null, { status: 201 }) });
    renderAt('/register');
    const box = await screen.findByRole('checkbox', { name: 'Send me news and offers by email' });
    expect(box).not.toBeChecked();
    await userEvent.type(screen.getByLabelText(/First name/), 'Sam');
    await userEvent.type(screen.getByLabelText(/Last name/), 'Lee');
    await userEvent.type(screen.getByRole('textbox', { name: /^Email/ }), 'sam@example.com');
    await userEvent.type(screen.getByLabelText(/^Password/), 'correct horse battery 9');
    await userEvent.click(box);
    await userEvent.click(screen.getByRole('button', { name: 'Create account' }));
    await screen.findByText(/sam@example.com/);
    expect(bodiesTo('/auth/register').at(-1)).toMatchObject({ email: 'sam@example.com', marketingOptIn: true });
  });
});

describe('email campaigns admin', () => {
  const ADMIN = signedIn({ permissions: ['account.manage', 'campaign.manage'] });
  const RESULTS = { recipients: 120, queued: 120, sent: 118, failed: 2, skipped: 3, waiting: 0, unsubscribed: 4, clickers: 30, clicks: 41, orders: 5, sales: 642.5 };
  const SENT: CampaignView = {
    id: 9, name: 'Spring runners', topic: 'NEWS', subject: 'New runners are in', preheader: '', blocks: [{ type: 'HEADING', text: 'Spring' }],
    audience: { provinces: [], levels: [], boughtWithinDays: null, neverBought: false, brandIds: [] },
    status: 'SENT', startedAt: '2026-12-10T15:00:00Z', finishedAt: '2026-12-10T15:05:00Z', createdBy: 'Jordan Admin',
    createdAt: '2026-12-09T15:00:00Z', updatedAt: '2026-12-10T15:05:00Z', version: 4, results: RESULTS,
    links: [{ path: '/new-arrivals', clicks: 41 }], senderReady: true,
  };

  it('reads store time as Toronto time', () => {
    expect(storeTimeToIso('2027-01-15T09:30')).toBe('2027-01-15T14:30:00.000Z');
    expect(storeTimeToIso('2027-07-15T09:30')).toBe('2027-07-15T13:30:00.000Z');
    expect(storeTimeToIso('not a time')).toBeNull();
  });

  it('shows results for a sent campaign', async () => {
    mockApi({ ...SHELL, '/auth/session': ADMIN, '/admin/campaigns/9': SENT });
    renderAt('/admin/campaigns/9');
    expect(await screen.findByRole('heading', { name: 'Spring runners', level: 1 })).toBeInTheDocument();
    expect(screen.getByText('People who clicked')).toBeInTheDocument();
    expect(screen.getByText('Orders ($642.50)')).toBeInTheDocument();
    expect(screen.getByRole('cell', { name: '/new-arrivals' })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Pause' })).not.toBeInTheDocument();
  });

  it('counts the audience live and shows the server\'s field errors on save', async () => {
    mockApi({
      ...SHELL, '/auth/session': ADMIN, '/admin/content/media': [], '/admin/brands': { items: [], total: 0, page: 1, pageSize: 25 },
      '/admin/campaigns/audience': { people: 1 },
      '/admin/campaigns': () => problem(400, 'VALIDATION_FAILED', 'Check the campaign.', [
        { field: 'name', code: 'REQUIRED', message: 'Give the campaign a name.' },
        { field: 'blocks[1].path', code: 'INVALID', message: 'Use a page on this store.' },
      ]),
    });
    renderAt('/admin/campaigns/new');
    expect(await screen.findAllByText('1 person matches')).not.toHaveLength(0);
    await userEvent.click(screen.getByRole('button', { name: 'Save draft' }));
    expect(await screen.findByText('Give the campaign a name.')).toBeInTheDocument();
  });
});
