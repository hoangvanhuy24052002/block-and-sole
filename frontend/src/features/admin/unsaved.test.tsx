import { QueryClientProvider } from '@tanstack/react-query';
import { act, fireEvent, render, renderHook, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { createMemoryRouter } from 'react-router';
import { RouterProvider } from 'react-router/dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { createQueryClient } from '@/app/queryClient';
import { routes } from '@/app/router';
import { useToasts } from '@/components/ui/toast-store';
import { SITE, mockApi, problem, sentTo, signedIn } from '@/test/apiMock';
import { useOrderAction } from './orders/queries';
import { useReturnAction } from './returns/queries';
import { useLocations as useStockLocations } from './inventory/queries';
import { useLocations as useEditorLocations } from './productQueries';
import type { AdminStore } from './stores/types';
import type { AdminTicket } from './support/types';

// Uploads go through XHR for their progress bar; here they take the mocked fetch like everything else.
const uploads = vi.hoisted(() => [] as FormData[]);
vi.mock('./upload', async () => {
  const { api } = await import('@/lib/api');
  return { uploadForm: (path: string, form: FormData) => { uploads.push(form); return api(path, { method: 'POST', body: {} }); } };
});

const staff = (...permissions: string[]) => signedIn({ mfa: 'VERIFIED', permissions: ['account.manage', ...permissions] });

function renderAt(path: string) {
  const router = createMemoryRouter(routes, { initialEntries: [path] });
  render(<QueryClientProvider client={createQueryClient()}><RouterProvider router={router} /></QueryClientProvider>);
  return router;
}

beforeEach(() => {
  useToasts.setState({ toasts: [] });
  uploads.length = 0;
});

const STORE: AdminStore = {
  id: 3, code: 'QSW', name: 'Queen Street West', active: true, slug: 'queen-street-west', addressLine1: '418 Queen St W', city: 'Toronto',
  province: 'ON', postalCode: 'M5V 2A7', timeZone: 'America/Toronto', offersPickup: true, listed: true,
  week: [{ day: 1, opensAt: '10:00', closesAt: '19:00' }], holidays: [], images: [], version: 1,
};

describe('store editor (I49)', () => {
  it('keeps unsaved hours when the details are saved', async () => {
    let store = STORE;
    mockApi({
      '/site': SITE, '/auth/session': staff('warehouse.manage'),
      '/admin/stores/3': () => store,
    });
    renderAt('/admin/stores/3');
    const opens = await screen.findByLabelText('Opens on Monday');
    fireEvent.change(opens, { target: { value: '08:00' } });
    const city = screen.getByLabelText(/^City/);
    fireEvent.change(city, { target: { value: 'York' } });
    store = { ...STORE, city: 'York', version: 2 };
    await userEvent.setup().click(screen.getByRole('button', { name: 'Save' }));
    await expect.poll(() => useToasts.getState().toasts.length).toBe(1);
    expect(screen.getByLabelText('Opens on Monday')).toHaveValue('08:00');
    expect(screen.getByLabelText(/^City/)).toHaveValue('York');
    await userEvent.setup().click(screen.getByRole('button', { name: /Save hours/ }));
    await expect.poll(() => sentTo('/admin/stores/3/hours').length).toBe(1);
    expect(sentTo('/admin/stores/3/hours')[0]?.body).toMatchObject({ version: 2 });
  });
});

describe('ticket settings (I49)', () => {
  it('stay as chosen when a reply is sent first', async () => {
    const ticket: AdminTicket = {
      number: 'SR-4K7M2Q9X', subject: 'Wrong size sent', category: 'ORDER', priority: 'NORMAL', status: 'WAITING_ON_US',
      customerName: 'Avery Stone', email: 'avery@example.com', guest: false, createdAt: '2026-12-14T17:00:00Z', version: 3,
      staff: [{ id: 2, name: 'Jordan' }], stores: [], messages: [], history: [],
    };
    mockApi({
      '/site': SITE, '/auth/session': staff('support.manage'), '/support/contact-options': { stores: [], maxFiles: 3, maxFileMegabytes: 5 },
      '/admin/support/tickets/SR-4K7M2Q9X': ticket,
      '/admin/support/tickets/SR-4K7M2Q9X/messages': { ...ticket, status: 'WAITING_ON_CUSTOMER', version: 4 },
    });
    renderAt('/admin/support/SR-4K7M2Q9X');
    const user = userEvent.setup();
    await user.selectOptions(await screen.findByLabelText(/^Priority/), 'HIGH');
    await user.type(screen.getByLabelText(/^Message to/), 'Sorry about that.');
    await user.click(screen.getByRole('button', { name: 'Send reply' }));
    await expect.poll(() => useToasts.getState().toasts.length).toBe(1);
    expect(screen.getByLabelText(/^Priority/)).toHaveValue('HIGH');
    // The field nobody touched follows the ticket.
    expect(screen.getByLabelText(/^Status/)).toHaveValue('WAITING_ON_CUSTOMER');
    await user.click(screen.getByRole('button', { name: 'Save changes' }));
    await expect.poll(() => sentTo('/admin/support/tickets/SR-4K7M2Q9X').at(-1)?.body).toEqual({ version: 4, priority: 'HIGH' });
  });
});

function campaign(version: number, subject = 'New shoes') {
  return {
    id: 70, name: 'Spring', topic: 'NEWS', subject, blocks: [{ type: 'HEADING', text: 'Hi' }],
    audience: { provinces: [], levels: [], boughtWithinDays: null, neverBought: false, brandIds: [] }, status: 'DRAFT', version,
    createdAt: '2026-12-22T10:00:00Z', updatedAt: '2026-12-22T10:00:00Z', senderReady: true, links: [],
    results: { recipients: 0, queued: 0, sent: 0, failed: 0, skipped: 0, waiting: 0, unsubscribed: 0, clickers: 0, clicks: 0, orders: 0, sales: 0 },
  };
}

describe('scheduling a campaign (I44)', () => {
  const shell = { '/site': SITE, '/auth/session': staff('campaign.manage'), '/admin/campaigns/audience': { people: 5 } };

  it('checks the date before saving anything', async () => {
    mockApi({ ...shell, '/admin/campaigns/70': campaign(1) });
    renderAt('/admin/campaigns/70');
    fireEvent.change(await screen.findByLabelText(/^Subject/), { target: { value: 'Newer shoes' } });
    fireEvent.change(screen.getByLabelText(/^Send at/), { target: { value: '2020-01-01T10:00' } });
    await userEvent.setup().click(screen.getByRole('button', { name: 'Schedule' }));
    expect(await screen.findByRole('alert')).toBeInTheDocument();
    expect(sentTo('/admin/campaigns/70').filter((c) => c.body)).toHaveLength(0);
  });

  it('keeps the message and the date when the server refuses after the save', async () => {
    let saved = campaign(1);
    mockApi({ ...shell, '/admin/campaigns/70': () => saved,
      '/admin/campaigns/70/schedule': () => problem(409, 'CONFLICT', 'Add the store address in Settings first.') });
    renderAt('/admin/campaigns/70');
    fireEvent.change(await screen.findByLabelText(/^Subject/), { target: { value: 'Newer shoes' } });
    const at = `${new Date().getFullYear() + 1}-06-01T10:00`;
    fireEvent.change(screen.getByLabelText(/^Send at/), { target: { value: at } });
    saved = campaign(2, 'Newer shoes');
    await userEvent.setup().click(screen.getByRole('button', { name: 'Schedule' }));
    await expect.poll(() => sentTo('/admin/campaigns/70/schedule').map((c) => c.body?.version)).toEqual([2]);
    await new Promise((done) => setTimeout(done, 300));
    expect(screen.getByText(/Add the store address in Settings first/)).toBeInTheDocument();
    expect(screen.getByLabelText(/^Send at/)).toHaveValue(at);
    // A second try uses the version that was just saved.
    await userEvent.setup().click(screen.getByRole('button', { name: 'Schedule' }));
    await expect.poll(() => sentTo('/admin/campaigns/70/schedule').map((c) => c.body?.version)).toEqual([2, 2]);
  });

  it('keeps the message when the campaign was new', async () => {
    mockApi({ ...shell, '/admin/campaigns': () => campaign(0), '/admin/campaigns/70': campaign(0),
      '/admin/campaigns/70/schedule': () => problem(409, 'CONFLICT', 'Add the store address in Settings first.') });
    const router = renderAt('/admin/campaigns/new');
    const at = `${new Date().getFullYear() + 1}-06-01T10:00`;
    fireEvent.change(await screen.findByLabelText(/^Send at/), { target: { value: at } });
    await userEvent.setup().click(screen.getByRole('button', { name: 'Schedule' }));
    await expect.poll(() => router.state.location.pathname).toBe('/admin/campaigns/70');
    await new Promise((done) => setTimeout(done, 300));
    expect(await screen.findByText(/Add the store address in Settings first/)).toBeInTheDocument();
    expect(screen.getByLabelText(/^Send at/)).toHaveValue(at);
  });
});

describe('store and warehouse lists (I24)', () => {
  it('do not share one saved answer between the stock pages and the product editor', async () => {
    let answers = 0;
    const answer = () => [{ id: ++answers, code: 'WH', name: `Answer ${answers}`, type: 'WAREHOUSE', active: true }];
    mockApi({ '/admin/locations': answer, '/admin/inventory/locations': answer });
    function Both() {
      const a = useStockLocations();
      const b = useEditorLocations();
      return <p>{a.data?.[0]?.name} / {b.data?.[0]?.name}</p>;
    }
    render(<QueryClientProvider client={createQueryClient()}><Both /></QueryClientProvider>);
    await waitFor(() => expect(screen.getByText(/Answer \d \/ Answer \d/)).toBeInTheDocument());
    expect(answers).toBe(2);
  });
});

describe('removing something asks first', () => {
  const holiday = { id: 9, date: '2026-12-26', note: 'Boxing Day' };
  const photo = { id: 4, url: '/media/front.jpg', srcSet: '/media/front.jpg 640w', alt: 'Front entrance', width: 1280, height: 720 };

  it.each([
    ['a holiday', { holidays: [holiday] }, 'Delete Boxing Day 2026-12-26', '/admin/stores/3/holidays/9'],
    ['a store photo', { images: [photo] }, 'Delete', '/admin/stores/3/images/4'],
  ])('%s', async (_what, extra, button, path) => {
    const store = { ...STORE, ...extra } as AdminStore;
    mockApi({ '/site': SITE, '/auth/session': staff('warehouse.manage'), '/admin/stores/3': store, [path]: STORE });
    renderAt('/admin/stores/3');
    const user = userEvent.setup();
    await user.click(await screen.findByRole('button', { name: button }));
    const dialog = await screen.findByRole('dialog');
    expect(sentTo(path)).toHaveLength(0);
    await user.click(within(dialog).getByRole('button', { name: 'Delete' }));
    await expect.poll(() => sentTo(path).length).toBe(1);
  });

  it('a brand logo', async () => {
    const brand = { id: 5, slug: 'northline', name: 'Northline', featured: false, active: true, productCount: 1, liveProductCount: 1,
      logo: { url: '/media/logo.png', permission: 'Email from Northline' }, version: 1, updatedAt: '2026-12-22T10:00:00Z' };
    mockApi({ '/site': SITE, '/auth/session': staff('product.manage', 'catalogue.manage'),
      '/admin/brands': { items: [brand], page: 1, pageSize: 25, total: 1 }, '/admin/brands/5/logo': { ...brand, logo: undefined } });
    renderAt('/admin/brands');
    const user = userEvent.setup();
    await user.click(await screen.findByRole('button', { name: 'Edit Northline' }));
    await user.click(await screen.findByRole('button', { name: 'Remove logo' }));
    expect(sentTo('/admin/brands/5/logo')).toHaveLength(0);
    await user.click(await screen.findByRole('button', { name: 'Yes, remove it' }));
    await expect.poll(() => sentTo('/admin/brands/5/logo').length).toBe(1);
  });
});

describe('internal notes', () => {
  it('leave out files picked for a reply, and keep them for that reply', async () => {
    const ticket: AdminTicket = {
      number: 'SR-4K7M2Q9X', subject: 'Wrong size sent', category: 'ORDER', priority: 'NORMAL', status: 'WAITING_ON_US',
      customerName: 'Avery Stone', email: 'avery@example.com', guest: false, createdAt: '2026-12-14T17:00:00Z', version: 3,
      staff: [], stores: [], messages: [], history: [],
    };
    mockApi({
      '/site': SITE, '/auth/session': staff('support.manage'), '/support/contact-options': { stores: [], maxFiles: 3, maxFileMegabytes: 5 },
      '/admin/support/tickets/SR-4K7M2Q9X': ticket, '/admin/support/tickets/SR-4K7M2Q9X/messages': ticket,
    });
    renderAt('/admin/support/SR-4K7M2Q9X');
    const user = userEvent.setup();
    await screen.findByLabelText(/^Message to/);
    const picker = document.querySelector<HTMLInputElement>('input[type="file"]');
    if (!picker) throw new Error('No file picker');
    await user.upload(picker, new File(['x'], 'label.png', { type: 'image/png' }));
    expect(await screen.findByText(/label\.png/)).toBeInTheDocument();
    await user.click(screen.getByRole('checkbox', { name: /nternal/ }));
    await user.type(screen.getByRole('textbox', { name: /note/i }), 'Check with the store.');
    await user.click(screen.getByRole('button', { name: /note/i }));
    await expect.poll(() => uploads.length).toBe(1);
    expect(uploads[0]?.getAll('files')).toHaveLength(0);
    expect(await screen.findByText(/label\.png/)).toBeInTheDocument();
  });
});

describe('campaign audience', () => {
  it('says when the count could not be loaded, and offers another try', async () => {
    let broken = true;
    mockApi({ '/site': SITE, '/auth/session': staff('campaign.manage'), '/admin/campaigns/70': campaign(1),
      '/admin/campaigns/audience': () => (broken ? problem(422, 'VALIDATION_FAILED', 'Not now.') : { people: 5 }) });
    renderAt('/admin/campaigns/70');
    expect(await screen.findByText(/couldn’t count/i)).toBeInTheDocument();
    expect(screen.queryByText('Counting…')).not.toBeInTheDocument();
    broken = false;
    await userEvent.setup().click(screen.getByRole('button', { name: 'Count again' }));
    expect((await screen.findAllByText(/5 people/)).length).toBeGreaterThan(0);
  });

  it('does not call a failed product search empty', async () => {
    const c = { ...campaign(1), blocks: [{ type: 'PRODUCTS', colourwayIds: [] }] };
    mockApi({ '/site': SITE, '/auth/session': staff('campaign.manage'), '/admin/campaigns/70': c, '/admin/campaigns/audience': { people: 5 },
      '/admin/campaigns/products': () => problem(422, 'VALIDATION_FAILED', 'Not now.') });
    renderAt('/admin/campaigns/70');
    const user = userEvent.setup();
    await user.type(await screen.findByLabelText('Find a product'), 'runner{Enter}');
    expect(await screen.findByRole('alert')).toBeInTheDocument();
    expect(screen.queryByText('No products match.')).not.toBeInTheDocument();
  });
});

describe('stock figures', () => {
  it.each(['return', 'order'] as const)('are read again after a step on an %s', async (kind) => {
    mockApi({ '/admin/returns/RT-1/approve': {}, '/admin/orders/BS-1/note': {}, '/admin/orders/BS-1/notes': {} });
    const client = createQueryClient();
    client.setQueryData(['admin', 'inventory', 'report'], {});
    const { result } = renderHook(() => ({ ret: useReturnAction('RT-1'), order: useOrderAction('BS-1') }), {
      wrapper: ({ children }) => <QueryClientProvider client={client}>{children}</QueryClientProvider>,
    });
    if (kind === 'return') await act(() => result.current.ret.mutateAsync({ kind: 'approve' }));
    else await act(() => result.current.order.mutateAsync({ kind: 'note', body: 'x' }));
    expect(client.getQueryState(['admin', 'inventory', 'report'])?.isInvalidated).toBe(true);
  });
});

describe('a staff member who lost their phone', () => {
  it('gets two-step sign-in reset, with a reason', async () => {
    const row = { id: 12, firstName: 'Jordan', lastName: 'Lee', email: 'jordan@example.com', status: 'ACTIVE', roles: ['ORDER_MANAGER'],
      twoStep: true, createdAt: '2026-12-01T10:00:00Z', self: false, version: 2 };
    mockApi({ '/site': SITE, '/auth/session': staff('staff.manage'), '/admin/staff/12': row, '/admin/staff/roles': [],
      '/admin/staff/12/activity': { items: [], page: 1, pageSize: 25, total: 0 }, '/admin/staff/12/two-step/reset': { ...row, twoStep: false } });
    renderAt('/admin/staff/12');
    const user = userEvent.setup();
    await user.click(await screen.findByRole('button', { name: 'Reset two-step sign-in' }));
    const dialog = await screen.findByRole('dialog');
    await user.click(within(dialog).getByRole('button', { name: 'Reset' }));
    expect(await within(dialog).findByText(/at least 3 characters/)).toBeInTheDocument();
    await user.type(within(dialog).getByRole('textbox', { name: /Reason/ }), 'Lost phone, checked by video call');
    await user.click(within(dialog).getByRole('button', { name: 'Reset' }));
    await expect.poll(() => sentTo('/admin/staff/12/two-step/reset').at(-1)?.body).toEqual({ reason: 'Lost phone, checked by video call' });
    expect(await screen.findByText('Two-step sign-in not set up yet')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Reset two-step sign-in' })).not.toBeInTheDocument();
  });
});
