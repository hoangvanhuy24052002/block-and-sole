import { QueryClientProvider } from '@tanstack/react-query';
import { render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { createMemoryRouter } from 'react-router';
import { RouterProvider } from 'react-router/dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { createQueryClient } from '@/app/queryClient';
import { routes } from '@/app/router';
import { useToasts } from '@/components/ui/toast-store';
import { ANONYMOUS, AVAILABILITY, IMAGE, NAVIGATION, PRODUCT, SITE, mockApi, problem, signedIn } from '@/test/apiMock';
import type { AdminRelease, AdminReleasePage } from '@/features/admin/releases/types';
import type { CalendarPage, ColourwayRelease, ProductReleaseView } from './types';

const SHELL = { '/site': SITE, '/navigation': NAVIGATION, '/search/popular': { searches: [] }, '/size-chart': { rows: [] } };
const CUSTOMER = signedIn({ permissions: ['account.manage', 'wishlist.manage', 'review.write'] });
const ADMIN = signedIn({ firstName: 'Dana', mfa: 'VERIFIED', permissions: ['account.manage', 'product.manage'] });

const IN_TWO_DAYS = new Date(Date.now() + 2 * 86_400_000 + 3_600_000).toISOString();
const LAST_WEEK = new Date(Date.now() - 7 * 86_400_000).toISOString();

const CALENDAR: CalendarPage = {
  items: [
    { slug: 'test-runner', productName: 'Test Runner', brand: 'Northline', colourway: 'Black/White', styleCode: 'NOR-1001-100',
      image: IMAGE, price: 220, currency: 'CAD', releaseAt: IN_TWO_DAYS, status: 'UPCOMING', membersOnly: true, purchaseLimit: 1, method: 'FIRST_COME' },
    { slug: 'court-low', productName: 'Court Low', brand: 'Northline', colourway: 'Sail', styleCode: 'NOR-2002-200',
      image: IMAGE, price: 160, currency: 'CAD', releaseAt: IN_TWO_DAYS, status: 'DELAYED', membersOnly: false, purchaseLimit: 2, method: 'FIRST_COME' },
  ],
  page: 1, pageSize: 24, total: 2,
};

function release(overrides: Partial<ColourwayRelease> = {}): ProductReleaseView {
  return {
    releases: [{
      styleCode: 'NOR-1001-100', status: 'UPCOMING', releaseAt: IN_TWO_DAYS, opensAt: IN_TWO_DAYS, earlyAccess: false,
      canBuy: false, reason: 'NOT_OPEN', membersOnly: true, purchaseLimit: 1, bought: 0, reminderSet: false, method: 'FIRST_COME',
      ...overrides,
    }],
    restockAlerts: [],
    serverTime: new Date().toISOString(),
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

function lastCall(path: string) {
  return vi.mocked(fetch).mock.calls.filter(([input]) => String(input instanceof Request ? input.url : input).includes(path)).at(-1);
}

beforeEach(() => {
  useToasts.setState({ toasts: [] });
});

describe('release calendar', () => {
  it('opens with the next release and lists releases by month with their status', async () => {
    mockApi({ ...SHELL, '/auth/session': ANONYMOUS, '/releases': CALENDAR });
    renderAt('/releases');
    expect(await screen.findByRole('heading', { name: 'Release calendar', level: 1 })).toBeInTheDocument();
    expect(await screen.findByText('Next release')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: /View release/ })).toHaveAttribute('href', '/products/test-runner?colour=NOR-1001-100');
    expect(screen.getByText('2 releases')).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: 'Court Low' })).toBeInTheDocument();
    expect(screen.getAllByText('Delayed').length).toBeGreaterThan(0);
    expect(screen.getByText('Members only')).toBeInTheDocument();
  });

  it('switches to past releases and says when there are none', async () => {
    mockApi({
      ...SHELL, '/auth/session': ANONYMOUS,
      '/releases': (url: URL) => (url.searchParams.get('view') === 'past' ? { ...CALENDAR, items: [], total: 0 } : CALENDAR),
    });
    const router = renderAt('/releases');
    const user = userEvent.setup();
    await user.click(await screen.findByRole('button', { name: 'Released' }));
    expect(await screen.findByText('No recent releases')).toBeInTheDocument();
    expect(router.state.location.search).toBe('?view=past');
  });
});

describe('release on the product page', () => {
  it('keeps checking until the server opens the release, and keeps the page when one check fails', async () => {
    const soon = new Date(Date.now() + 300).toISOString();
    let checks = 0;
    let products = 0;
    mockApi({
      ...SHELL, '/auth/session': CUSTOMER,
      '/products/test-runner': () => (++products === 2 ? problem(500, 'INTERNAL_ERROR', 'Down for a moment.') : PRODUCT),
      '/products/test-runner/availability': AVAILABILITY,
      // The server is a moment behind: the first check after zero still says Upcoming.
      '/products/test-runner/release': () => (++checks < 3 ? release({ releaseAt: soon, opensAt: soon })
        : release({ status: 'AVAILABLE', releaseAt: soon, opensAt: soon, canBuy: true, reason: undefined })),
    });
    renderAt('/products/test-runner');
    expect(await screen.findByText('Upcoming')).toBeInTheDocument();
    expect(await screen.findByRole('button', { name: /Select size/ }, { timeout: 12_000 })).toBeInTheDocument();
    expect(screen.getByRole('heading', { level: 1, name: 'Test Runner' })).toBeInTheDocument();
  }, 20_000);

  it('does not replace the page with an error when a recheck fails', async () => {
    let fail = false;
    mockApi({
      ...SHELL, '/auth/session': CUSTOMER,
      '/products/test-runner': () => (fail ? problem(400, 'BAD', 'Down for a moment.') : PRODUCT),
      '/products/test-runner/availability': AVAILABILITY, '/products/test-runner/release': release(),
    });
    const client = createQueryClient();
    render(<QueryClientProvider client={client}><RouterProvider router={createMemoryRouter(routes, { initialEntries: ['/products/test-runner'] })} /></QueryClientProvider>);
    expect(await screen.findByRole('heading', { level: 1, name: 'Test Runner' })).toBeInTheDocument();
    fail = true;
    await client.refetchQueries({ queryKey: ['product', 'test-runner'], exact: true }).catch(() => undefined);
    await new Promise((done) => setTimeout(done, 100));
    expect(screen.getByRole('heading', { level: 1, name: 'Test Runner' })).toBeInTheDocument();
  });

  it('counts down, hides the bag button and sends visitors to sign in for a reminder', async () => {
    mockApi({
      ...SHELL, '/auth/session': ANONYMOUS, '/products/test-runner': PRODUCT,
      '/products/test-runner/availability': AVAILABILITY, '/products/test-runner/release': release(),
    });
    const router = renderAt('/products/test-runner');
    const panel = await screen.findByRole('region', { name: 'Release' });
    expect(within(panel).getByText('Upcoming')).toBeInTheDocument();
    expect(within(panel).getByText('Limit 1 pair per customer')).toBeInTheDocument();
    expect(within(panel).getByText(/Members only/)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /Add to bag/ })).not.toBeInTheDocument();

    const user = userEvent.setup();
    await user.click(within(panel).getByRole('button', { name: 'Notify me' }));
    expect(router.state.location.pathname).toBe('/sign-in');
    expect(router.state.location.search).toContain(encodeURIComponent('notify=release'));
  });

  it('sets a reminder for a signed-in customer', async () => {
    let on = false;
    mockApi({
      ...SHELL, '/auth/session': CUSTOMER, '/products/test-runner': PRODUCT,
      '/products/test-runner/availability': AVAILABILITY,
      '/products/test-runner/release': () => release({ reminderSet: on }),
      '/account/reminders/releases/NOR-1001-100': () => { on = true; return new Response(null, { status: 204 }); },
    });
    renderAt('/products/test-runner');
    const user = userEvent.setup();
    await user.click(await screen.findByRole('button', { name: 'Notify me' }));
    expect(await screen.findByRole('button', { name: 'Reminder set' })).toHaveAttribute('aria-pressed', 'true');
    expect(lastCall('/account/reminders/releases/NOR-1001-100')?.[1]?.method).toBe('PUT');
    expect(useToasts.getState().toasts.map((t) => t.message)).toContain('We will email you when it opens.');
  });

  it('lets the member buy once open and shows what they already have', async () => {
    mockApi({
      ...SHELL, '/auth/session': CUSTOMER, '/products/test-runner': PRODUCT,
      '/products/test-runner/availability': AVAILABILITY,
      '/products/test-runner/release': release({ status: 'AVAILABLE', releaseAt: LAST_WEEK, opensAt: LAST_WEEK, canBuy: true,
        reason: undefined, purchaseLimit: 2, bought: 1 }),
    });
    renderAt('/products/test-runner');
    const panel = await screen.findByRole('region', { name: 'Release' });
    expect(within(panel).getByText('Available')).toBeInTheDocument();
    expect(within(panel).getByText('You have 1 pair from this release.')).toBeInTheDocument();
    expect(await screen.findByRole('button', { name: /Select size/ })).toBeInTheDocument();
  });

  it('tells an Elite Collector when their early window opens', async () => {
    const early = new Date(Date.now() + 86_400_000).toISOString();
    mockApi({
      ...SHELL, '/auth/session': CUSTOMER, '/products/test-runner': PRODUCT,
      '/products/test-runner/availability': AVAILABILITY,
      '/products/test-runner/release': release({ earlyAccess: true, opensAt: early }),
    });
    renderAt('/products/test-runner');
    const panel = await screen.findByRole('region', { name: 'Release' });
    expect(within(panel).getByText('Elite')).toBeInTheDocument();
    expect(within(panel).getByText(/Elite Collectors can buy from/)).toBeInTheDocument();
  });

  it('offers a back-in-stock email for a sold-out size', async () => {
    mockApi({
      ...SHELL, '/auth/session': CUSTOMER, '/products/test-runner': PRODUCT,
      '/products/test-runner/availability': AVAILABILITY,
      '/products/test-runner/release': { releases: [], restockAlerts: [], serverTime: new Date().toISOString() },
      '/account/reminders/restock/S-11': () => new Response(null, { status: 204 }),
    });
    renderAt('/products/test-runner');
    const user = userEvent.setup();
    await user.click(await screen.findByRole('radio', { name: /11/ }));
    await user.click(await screen.findByRole('button', { name: 'Email me when it is back' }));
    expect(lastCall('/account/reminders/restock/S-11')?.[1]?.method).toBe('PUT');
  });
});

describe('reminders page', () => {
  it('lists reminders and removes one', async () => {
    mockApi({
      ...SHELL, '/auth/session': CUSTOMER,
      '/account/reminders': { items: [
        { id: 3, kind: 'RELEASE', slug: 'test-runner', productName: 'Test Runner', brand: 'Northline', colourway: 'Black/White',
          styleCode: 'NOR-1001-100', image: IMAGE, releaseAt: IN_TWO_DAYS, status: 'UPCOMING', createdAt: LAST_WEEK },
      ] },
      '/account/reminders/3': () => new Response(null, { status: 204 }),
    });
    renderAt('/account/reminders');
    expect(await screen.findByRole('heading', { name: 'Reminders', level: 1 })).toBeInTheDocument();
    expect(await screen.findByRole('link', { name: 'Northline Test Runner' })).toHaveAttribute('href', '/products/test-runner?colour=NOR-1001-100');
    const user = userEvent.setup();
    await user.click(screen.getByRole('button', { name: 'Remove reminder for Northline Test Runner' }));
    expect(await screen.findByText('No reminders')).toBeInTheDocument();
  });
});

const ADMIN_ROW: AdminRelease = {
  id: 9, productId: 1, productName: 'Test Runner', productStatus: 'COMING_SOON', brand: 'Northline', colourway: 'Black/White',
  styleCode: 'NOR-1001-100', image: IMAGE, price: 220, releaseAt: IN_TWO_DAYS, state: 'SCHEDULED', status: 'UPCOMING',
  purchaseLimit: 1, membersOnly: true, effectiveEarlyMinutes: 30, reminders: 4, pairsOrdered: 0, opened: false, version: 2,
  method: 'FIRST_COME',
};

describe('release draws on the product page', () => {
  const OPEN = { method: 'DRAW' as const, drawPhase: 'OPEN' as const, reason: 'DRAW' as const,
    entryOpensAt: LAST_WEEK };

  it('enters the draw with the chosen size, then offers to withdraw', async () => {
    let entered = false;
    mockApi({
      ...SHELL, '/auth/session': CUSTOMER, '/products/test-runner': PRODUCT,
      '/products/test-runner/availability': AVAILABILITY,
      '/products/test-runner/release': () => release({ ...OPEN,
        entry: entered ? { id: 1, status: 'ENTERED', sku: 'S-9', size: '9' } : undefined }),
      '/releases/NOR-1001-100/entry': () => { entered = true; return { id: 1, status: 'ENTERED', sku: 'S-9', size: '9' }; },
    });
    renderAt('/products/test-runner');
    const panel = await screen.findByRole('region', { name: 'Release draw' });
    expect(within(panel).getByText('Entries close and the draw runs')).toBeInTheDocument();
    expect(within(panel).getByRole('link', { name: 'Draw rules' })).toHaveAttribute('href', '/help/draws');
    expect(screen.queryByRole('button', { name: /Add to bag/ })).not.toBeInTheDocument();

    const user = userEvent.setup();
    await user.click(screen.getAllByRole('radio')[0] as HTMLElement);
    await user.click(within(panel).getByRole('button', { name: /Enter the draw in size/ }));
    expect(JSON.parse(String(lastCall('/releases/NOR-1001-100/entry')?.[1]?.body))).toEqual({ sku: 'S-9' });
    expect(await within(panel).findByText('You are entered in size 9. We will email you the result.')).toBeInTheDocument();
    expect(within(panel).getByRole('button', { name: 'Withdraw my entry' })).toBeInTheDocument();
  });

  it('sends visitors to sign in before entering', async () => {
    mockApi({
      ...SHELL, '/auth/session': ANONYMOUS, '/products/test-runner': PRODUCT,
      '/products/test-runner/availability': AVAILABILITY, '/products/test-runner/release': release(OPEN),
    });
    renderAt('/products/test-runner');
    const link = await screen.findByRole('link', { name: 'Sign in to enter' });
    expect(link.getAttribute('href')).toContain('/sign-in?next=');
  });

  it('tells a winner their pair is held in the bag until the time to pay', async () => {
    mockApi({
      ...SHELL, '/auth/session': CUSTOMER, '/products/test-runner': PRODUCT,
      '/products/test-runner/availability': AVAILABILITY,
      '/products/test-runner/release': release({ ...OPEN, drawPhase: 'RESULTS', status: 'SOLD_OUT', releaseAt: LAST_WEEK,
        entry: { id: 1, status: 'WON', sku: 'S-9', size: '9', payBy: IN_TWO_DAYS } }),
    });
    renderAt('/products/test-runner');
    expect(await screen.findByText('You won')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Go to your bag' })).toHaveAttribute('href', '/bag');
    expect(screen.queryByRole('button', { name: /Email me when it is back/ })).not.toBeInTheDocument();
  });

  it('shows a waitlist place', async () => {
    mockApi({
      ...SHELL, '/auth/session': CUSTOMER, '/products/test-runner': PRODUCT,
      '/products/test-runner/availability': AVAILABILITY,
      '/products/test-runner/release': release({ ...OPEN, drawPhase: 'RESULTS', status: 'SOLD_OUT', releaseAt: LAST_WEEK,
        entry: { id: 1, status: 'WAITLIST', sku: 'S-9', size: '9', waitlistPosition: 3 } }),
    });
    renderAt('/products/test-runner');
    expect(await screen.findByText(/You are number 3 on the waitlist for size 9/)).toBeInTheDocument();
  });
});

describe('admin releases', () => {
  it('lists releases and delays one with a note', async () => {
    const page: AdminReleasePage = { items: [ADMIN_ROW], page: 1, pageSize: 20, total: 1 };
    mockApi({
      ...SHELL, '/auth/session': ADMIN, '/admin/releases': page,
      '/admin/releases/9/delay': () => ({ ...ADMIN_ROW, state: 'DELAYED', status: 'DELAYED', version: 3 }),
    });
    renderAt('/admin/releases');
    expect(await screen.findByRole('heading', { name: 'Releases', level: 1 })).toBeInTheDocument();
    expect(await screen.findByText('1 pair per customer')).toBeInTheDocument();
    expect(screen.getByText('Members only · Elite 30 min early')).toBeInTheDocument();

    const user = userEvent.setup();
    await user.click(screen.getByRole('button', { name: 'Delay Test Runner · Black/White' }));
    const dialog = await screen.findByRole('dialog');
    expect(within(dialog).getByText(/4 customers with a reminder will be emailed/)).toBeInTheDocument();
    await user.type(within(dialog).getByLabelText(/Note for customers/), 'Factory delay');
    await user.click(within(dialog).getByRole('button', { name: 'Delay release' }));
    expect(JSON.parse(String(lastCall('/admin/releases/9/delay')?.[1]?.body))).toEqual({ note: 'Factory delay', version: 2 });
    expect(useToasts.getState().toasts.map((t) => t.message)).toContain('Release delayed.');
  });

  it('shows the results and audit trail of a draw and runs it once entries close', async () => {
    const row: AdminRelease = { ...ADMIN_ROW, method: 'DRAW', drawPhase: 'DRAWING', entryOpensAt: LAST_WEEK, effectiveEarlyMinutes: 0 };
    let drawn = false;
    const draw = () => ({
      phase: drawn ? 'RESULTS' : 'DRAWING', entryOpensAt: LAST_WEEK, closesAt: LAST_WEEK, entries: 3,
      drawnAt: drawn ? LAST_WEEK : undefined,
      sizes: [{ sku: 'S-9', size: '9', entries: 3, won: drawn ? 1 : 0, offered: 0, purchased: 0, expired: 0,
        waitlist: drawn ? 2 : 0, notSelected: 0, available: drawn ? 0 : 1 }],
      events: [{ id: 1, event: 'ENTERED', entryId: 1, entrant: 'Ari M.', detail: 'Size 9', at: LAST_WEEK }],
    });
    mockApi({
      ...SHELL, '/auth/session': ADMIN, '/admin/releases': { items: [row], page: 1, pageSize: 20, total: 1 },
      '/admin/releases/9/draw': () => {
        if (vi.mocked(fetch).mock.calls.at(-1)?.[1]?.method === 'POST') {
          drawn = true;
          return { ran: true, entries: 3, winners: 1, waitlisted: 2 };
        }
        return draw();
      },
    });
    renderAt('/admin/releases');
    expect(await screen.findByText('Entries closed: ready to draw')).toBeInTheDocument();
    const user = userEvent.setup();
    await user.click(screen.getByRole('button', { name: 'Draw results for Test Runner · Black/White' }));
    const dialog = await screen.findByRole('dialog');
    expect(await within(dialog).findByText('Ari M.', { exact: false })).toBeInTheDocument();
    expect(within(dialog).queryByRole('button', { name: /winner/i })).not.toBeInTheDocument();
    await user.click(within(dialog).getByRole('button', { name: 'Run draw' }));
    expect(useToasts.getState().toasts.map((x) => x.message)).toContain('Draw run: 1 winner(s), 2 on the waitlist.');
    expect(await within(dialog).findByText('Drawn: winners paying, waitlist next')).toBeInTheDocument();
  });

  it('schedules a release for a colourway and shows server field errors', async () => {
    mockApi({
      ...SHELL, '/auth/session': ADMIN, '/admin/releases': (url: URL) => (url.search.includes('view')
        ? { items: [], page: 1, pageSize: 20, total: 0 }
        : problem(400, 'VALIDATION_FAILED', 'Check the fields.', [{ field: 'releaseAt', code: 'FUTURE', message: 'Pick a time at least a minute from now.' }])),
      '/admin/releases/colourways': [{ colourwayId: 4, styleCode: 'NOR-1001-100', productName: 'Test Runner', brand: 'Northline',
        colourway: 'Black/White', productStatus: 'DRAFT', image: IMAGE }],
    });
    renderAt('/admin/releases');
    const user = userEvent.setup();
    await user.click(await screen.findByRole('button', { name: 'Schedule release' }));
    const dialog = await screen.findByRole('dialog');
    await user.click(await within(dialog).findByRole('button', { name: /Northline Test Runner/ }));
    const time = within(dialog).getByLabelText(/Release time/);
    await user.type(time, '2027-03-01T10:00');
    await user.click(within(dialog).getByRole('button', { name: 'Save' }));
    expect(await within(dialog).findByText('Pick a time at least a minute from now.')).toBeInTheDocument();
    const body = JSON.parse(String(lastCall('/admin/releases')?.[1]?.body));
    expect(body).toMatchObject({ styleCode: 'NOR-1001-100', purchaseLimit: 1, membersOnly: true, earlyMinutes: null,
      method: 'FIRST_COME', entryOpensAt: null });
  });
});
