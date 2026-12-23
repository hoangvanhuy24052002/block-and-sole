import { QueryClientProvider } from '@tanstack/react-query';
import { fireEvent, render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { createMemoryRouter } from 'react-router';
import { RouterProvider } from 'react-router/dom';
import { beforeEach, describe, expect, it } from 'vitest';
import { createQueryClient } from '@/app/queryClient';
import { routes } from '@/app/router';
import { useToasts } from '@/components/ui/toast-store';
import { SITE, mockApi, sentTo, signedIn } from '@/test/apiMock';

const MARKETER = signedIn({ mfa: 'VERIFIED', permissions: ['account.manage', 'campaign.manage'] });

const NEXT_YEAR = `${new Date().getFullYear() + 1}-06-01T10:00`;

function view(id: number, status: string, version: number) {
  return {
    id, name: 'Spring', topic: 'NEWS', subject: 'New shoes', blocks: [{ type: 'HEADING', text: 'Hi' }],
    audience: { provinces: [], levels: [], boughtWithinDays: null, neverBought: false, brandIds: [] }, status, version,
    createdAt: '2026-12-22T10:00:00Z', updatedAt: '2026-12-22T10:00:00Z', senderReady: true, links: [],
    scheduledAt: status === 'SCHEDULED' ? '2027-06-01T14:00:00Z' : undefined,
    results: { recipients: 0, queued: 0, sent: 0, failed: 0, skipped: 0, waiting: 0, unsubscribed: 0, clickers: 0, clicks: 0, orders: 0, sales: 0 },
  };
}

/** The new-campaign page, on a server that saves every campaign it is sent. */
function openNew() {
  let nextId = 70;
  mockApi({
    '/auth/session': MARKETER,
    '/site': SITE,
    '/admin/campaigns/audience': { people: 5 },
    '/admin/campaigns': () => view(nextId++, 'DRAFT', 0),
    '/admin/campaigns/70/schedule': () => view(70, 'SCHEDULED', 1),
    '/admin/campaigns/71/schedule': () => view(71, 'SCHEDULED', 1),
    '/admin/campaigns/70/test': { to: 'a***@example.com' },
    '/admin/campaigns/71/test': { to: 'a***@example.com' },
  });
  const router = createMemoryRouter(routes, { initialEntries: ['/admin/campaigns/new'] });
  render(<QueryClientProvider client={createQueryClient()}><RouterProvider router={router} /></QueryClientProvider>);
  return router;
}

const created = () => sentTo('/admin/campaigns').filter((call) => call.body);
const settled = () => new Promise((done) => setTimeout(done, 300));

describe('a new campaign', () => {
  beforeEach(() => useToasts.setState({ toasts: [] }));

  it('is made and scheduled once when Schedule is double-clicked', async () => {
    const router = openNew();
    const user = userEvent.setup();
    fireEvent.change(await screen.findByLabelText(/^Send at/), { target: { value: NEXT_YEAR } });
    await user.dblClick(screen.getByRole('button', { name: 'Schedule' }));
    await expect.poll(() => router.state.location.pathname).toBe('/admin/campaigns/70');
    await settled();
    expect(created()).toHaveLength(1);
    expect(sentTo('/admin/campaigns/70/schedule')).toHaveLength(1);
  });

  it('is made and sent once when Send now is double-clicked', async () => {
    const router = openNew();
    const user = userEvent.setup();
    await screen.findAllByText(/5 people/);
    await user.click(screen.getByRole('button', { name: /^Send now/ }));
    const dialog = await screen.findByRole('dialog');
    const confirm = within(dialog).getAllByRole('button').at(-1);
    if (!confirm) throw new Error('no confirm button');
    await user.dblClick(confirm);
    await expect.poll(() => router.state.location.pathname).toBe('/admin/campaigns/70');
    await settled();
    expect(created()).toHaveLength(1);
    expect(sentTo('/admin/campaigns/70/schedule')).toHaveLength(1);
  });

  it('is made once when different buttons are clicked quickly', async () => {
    const router = openNew();
    fireEvent.change(await screen.findByLabelText(/^Send at/), { target: { value: NEXT_YEAR } });
    const schedule = screen.getByRole('button', { name: 'Schedule' });
    fireEvent.click(screen.getByRole('button', { name: /^Save draft/ }));
    fireEvent.click(schedule);
    await expect.poll(() => router.state.location.pathname).toBe('/admin/campaigns/70');
    await settled();
    expect(created()).toHaveLength(1);
  });
});
