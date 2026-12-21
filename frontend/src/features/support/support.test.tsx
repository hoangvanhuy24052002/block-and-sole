import { QueryClientProvider } from '@tanstack/react-query';
import { render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { createMemoryRouter } from 'react-router';
import { RouterProvider } from 'react-router/dom';
import { beforeEach, describe, expect, it } from 'vitest';
import { createQueryClient } from '@/app/queryClient';
import { routes } from '@/app/router';
import { useToasts } from '@/components/ui/toast-store';
import { ANONYMOUS, NAVIGATION, SITE, mockApi, signedIn } from '@/test/apiMock';
import { formatStoreDate, formatStoreTime } from '@/features/stores/format';
import type { StoreDetail, StoreSearch, StoreSummary } from '@/features/stores/types';
import type { AdminTicket } from '@/features/admin/support/types';
import type { ContactOptions, Ticket } from './types';

const SHELL = { '/site': SITE, '/navigation': NAVIGATION, '/search/popular': { searches: [] } };
const CUSTOMER = signedIn({ permissions: ['account.manage', 'support.use'] });
const OPTIONS: ContactOptions = { stores: [{ id: 3, name: 'Queen Street West', city: 'Toronto' }], maxFiles: 3, maxFileMegabytes: 5 };

const STORE: StoreSummary = {
  slug: 'queen-street-west', name: 'Queen Street West', addressLine1: '418 Queen Street West', city: 'Toronto', province: 'ON',
  postalCode: 'M5V 2A7', phone: '416-555-0142', offersPickup: true, timeZone: 'America/Toronto',
  today: { date: '2026-12-19', opensAt: '10:00', closesAt: '19:00', openNow: true },
  directionsUrl: 'https://www.google.com/maps/dir/?api=1&destination=418%20Queen%20Street%20West',
};

const TICKET: Ticket = {
  number: 'SR-4K7M2Q9X', subject: 'Wrong size sent', category: 'ORDER', status: 'WAITING_ON_CUSTOMER', orderNumber: 'BS-7K2M9QXA',
  createdAt: '2026-12-14T17:00:00Z', canReply: true,
  messages: [
    { id: 1, fromStaff: false, author: 'You', message: 'I ordered a 9 and got a 10.', createdAt: '2026-12-14T17:00:00Z', attachments: [] },
    { id: 2, fromStaff: true, author: 'Jordan', message: 'Sorry about that. Can you send a photo of the label?', createdAt: '2026-12-15T15:00:00Z', attachments: [] },
  ],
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

beforeEach(() => {
  useToasts.setState({ toasts: [] });
});

describe('store locator', () => {
  it('formats store-local times and dates without moving them across zones', () => {
    expect(formatStoreTime('18:30')).toMatch(/6:30\s?p\.m\./);
    expect(formatStoreDate('2026-12-26')).toMatch(/Dec\.? 26/);
  });

  it('lists stores with today\'s hours and a directions link, and searches by postal code', async () => {
    const calls = mockApi({
      ...SHELL, '/auth/session': ANONYMOUS,
      '/stores': (url: URL): StoreSearch => (url.searchParams.get('q')
        ? { stores: [STORE], matchedBy: 'POSTAL_AREA' }
        : { stores: [STORE, { ...STORE, slug: 'granville-street', name: 'Granville Street', city: 'Vancouver', timeZone: 'America/Vancouver' }], matchedBy: 'ALL' }),
    });
    renderAt('/stores');
    expect(await screen.findByRole('heading', { name: 'Find a store', level: 1 })).toBeInTheDocument();
    expect(await screen.findByText('2 stores')).toBeInTheDocument();
    const card = screen.getByRole('link', { name: 'Queen Street West' }).closest('li');
    if (!card) throw new Error('no store card');
    expect(within(card).getByText('Open now')).toBeInTheDocument();
    expect(within(card).getByRole('link', { name: /Directions/ })).toHaveAttribute('href', STORE.directionsUrl);
    expect(within(card).getByText('In-store pickup')).toBeInTheDocument();

    const user = userEvent.setup();
    await user.type(screen.getByRole('textbox', { name: 'City or postal code' }), 'M5V 1A1');
    await user.click(screen.getByRole('button', { name: 'Search' }));
    expect(await screen.findByText('1 store near M5V 1A1')).toBeInTheDocument();
    expect(calls.some((u) => u.pathname === '/api/v1/stores' && u.searchParams.get('q') === 'M5V 1A1')).toBe(true);
  });

  it('shows weekly and holiday hours and looks up stock from a pasted product address', async () => {
    const detail: StoreDetail = {
      store: STORE, description: 'Two floors of runners.', images: [],
      week: [1, 2, 3, 4, 5, 6, 7].map((day) => (day === 7 ? { day } : { day, opensAt: '10:00', closesAt: '20:00' })),
      upcomingHolidays: [{ id: 1, date: '2026-12-25', note: 'Christmas Day' }],
    };
    const calls = mockApi({
      ...SHELL, '/auth/session': ANONYMOUS, '/stores/queen-street-west': detail,
      '/stores/queen-street-west/stock': {
        productSlug: 'air-runner-90', productName: 'Air Runner 90', brand: 'Northline',
        colours: [{ name: 'Black/White', styleCode: 'NL-100', sizes: [{ sku: 'A-9', size: '9', level: 'LOW' }, { sku: 'A-10', size: '10', level: 'OUT' }] }],
      },
    });
    renderAt('/stores/queen-street-west');
    expect(await screen.findByRole('heading', { name: 'Queen Street West', level: 1 })).toBeInTheDocument();
    const hours = screen.getByRole('table');
    expect(within(hours).getByRole('row', { name: /Sunday Closed/ })).toBeInTheDocument();
    expect(screen.getByText(/Christmas Day/)).toBeInTheDocument();

    const user = userEvent.setup();
    await user.type(screen.getByRole('textbox', { name: 'Product page address' }), 'https://shop.example/products/air-runner-90?colour=NL-100');
    await user.click(screen.getByRole('button', { name: 'Check stock' }));
    expect(await screen.findByText('Low stock')).toBeInTheDocument();
    expect(screen.getByText('Out of stock')).toBeInTheDocument();
    expect(calls.some((u) => u.pathname.endsWith('/stock') && u.searchParams.get('product') === 'air-runner-90')).toBe(true);
  });
});

describe('contact and support tickets', () => {
  it('asks guests for a name and email and checks the form before sending', async () => {
    mockApi({ ...SHELL, '/auth/session': ANONYMOUS, '/support/contact-options': OPTIONS });
    renderAt('/help/contact');
    const user = userEvent.setup();
    await user.click(await screen.findByRole('button', { name: 'Send message' }));
    expect(await screen.findByText('Enter your name.')).toBeInTheDocument();
    expect(screen.getByText('Choose a topic.')).toBeInTheDocument();
    expect(screen.getByText('Add a subject.')).toBeInTheDocument();
    await user.type(screen.getByRole('textbox', { name: /Subject/ }), 'Hello <b>');
    await user.click(screen.getByRole('button', { name: 'Send message' }));
    expect(await screen.findAllByText('Please remove the < and > characters.')).not.toHaveLength(0);
    expect(within(screen.getByRole('combobox', { name: /Store/ })).getAllByRole('option').map((o) => o.textContent))
      .toEqual(['No particular store', 'Queen Street West, Toronto']);
  });

  it('does not ask signed-in customers for their email', async () => {
    mockApi({ ...SHELL, '/auth/session': CUSTOMER, '/support/contact-options': OPTIONS });
    renderAt('/help/contact');
    expect(await screen.findByText(/Signed in as avery@example.com/)).toBeInTheDocument();
    expect(screen.queryByRole('textbox', { name: /Email/ })).not.toBeInTheDocument();
  });

  it('shows a customer\'s ticket conversation with the reply box', async () => {
    mockApi({
      ...SHELL, '/auth/session': CUSTOMER, '/support/contact-options': OPTIONS,
      '/account/support/tickets': { items: [{ number: TICKET.number, subject: TICKET.subject, category: 'ORDER', status: TICKET.status,
        createdAt: TICKET.createdAt, lastMessageAt: '2026-12-15T15:00:00Z' }], page: 1, pageSize: 10, total: 1 },
      [`/account/support/tickets/${TICKET.number}`]: TICKET,
    });
    renderAt('/account/support');
    const user = userEvent.setup();
    expect(await screen.findByText('Waiting for your reply')).toBeInTheDocument();
    await user.click(screen.getByRole('link', { name: /Wrong size sent/ }));
    expect(await screen.findByRole('heading', { name: 'Wrong size sent', level: 1 })).toBeInTheDocument();
    const thread = screen.getByRole('list', { name: 'Conversation' });
    expect(within(thread).getByText('Jordan, Block & Sole')).toBeInTheDocument();
    expect(screen.getByRole('textbox', { name: 'Your message' })).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Send reply' }));
    expect(await screen.findByText('Write your message.')).toBeInTheDocument();
  });

  it('explains a closed ticket instead of offering a reply', async () => {
    mockApi({ ...SHELL, '/auth/session': CUSTOMER, '/support/contact-options': OPTIONS,
      [`/account/support/tickets/${TICKET.number}`]: { ...TICKET, status: 'CLOSED', canReply: false } });
    renderAt(`/account/support/${TICKET.number}`);
    expect(await screen.findByText(/This ticket is closed/)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Send reply' })).not.toBeInTheDocument();
  });

  it('tells a guest when the emailed link has no token', async () => {
    mockApi({ ...SHELL, '/auth/session': ANONYMOUS, '/support/contact-options': OPTIONS });
    renderAt('/help/contact/ticket');
    expect(await screen.findByText('This link does not work')).toBeInTheDocument();
  });
});

describe('notifications', () => {
  it('shows the unread count on the bell and lists notifications', async () => {
    mockApi({
      ...SHELL, '/auth/session': CUSTOMER,
      '/account/notifications/unread': { unread: 2 },
      '/account/notifications': { items: [
        { id: 5, topic: 'SUPPORT', title: 'New reply on SR-4K7M2Q9X', body: 'Jordan replied.', link: `/account/support/${TICKET.number}`, read: false, createdAt: '2026-12-15T15:00:00Z' },
        { id: 4, topic: 'ORDER', title: 'Order shipped', body: 'On its way.', read: true, createdAt: '2026-12-12T15:00:00Z' },
      ], unread: 1, page: 1, pageSize: 20, total: 2 },
    });
    renderAt('/account/notifications');
    expect(await screen.findByRole('link', { name: 'Notifications, 2 unread' })).toBeInTheDocument();
    expect(await screen.findByText('New reply on SR-4K7M2Q9X')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'View ticket' })).toBeInTheDocument();
    expect(screen.getAllByRole('button', { name: 'Mark as read' })).toHaveLength(1);
    expect(screen.getByRole('button', { name: 'Mark all as read' })).toBeInTheDocument();
  });

  it('lets customers turn off optional emails only', async () => {
    mockApi({
      ...SHELL, '/auth/session': CUSTOMER, '/account/notifications/unread': { unread: 0 },
      '/account/notification-preferences': [
        { topic: 'ORDER', inApp: true, email: true, emailOptional: false },
        { topic: 'RELEASE', inApp: true, email: true, emailOptional: true },
      ],
    });
    renderAt('/account/notifications/settings');
    expect(await screen.findByRole('group', { name: 'Orders' })).toBeInTheDocument();
    expect(within(screen.getByRole('group', { name: 'Orders' })).queryByRole('checkbox', { name: 'Email me' })).not.toBeInTheDocument();
    expect(within(screen.getByRole('group', { name: 'Release reminders' })).getByRole('checkbox', { name: 'Email me' })).toBeChecked();
  });
});

describe('support inbox', () => {
  it('shows internal notes and the history to staff', async () => {
    const ticket: AdminTicket = {
      number: TICKET.number, subject: TICKET.subject, category: 'ORDER', priority: 'HIGH', status: 'WAITING_ON_US',
      customerName: 'Avery Stone', email: 'avery@example.com', guest: false, customerId: 7, orderNumber: 'BS-7K2M9QXA',
      createdAt: TICKET.createdAt, version: 3, staff: [{ id: 2, name: 'Jordan' }], stores: OPTIONS.stores,
      messages: [
        { id: 1, fromStaff: false, internal: false, author: 'Avery Stone', message: 'I ordered a 9 and got a 10.', createdAt: TICKET.createdAt, attachments: [] },
        { id: 2, fromStaff: true, internal: true, author: 'Jordan', message: 'Checked the warehouse scan.', createdAt: '2026-12-15T14:00:00Z', attachments: [] },
      ],
      history: [
        { event: 'OPENED', by: 'Avery Stone', at: TICKET.createdAt },
        { event: 'PRIORITY', from: 'NORMAL', to: 'HIGH', by: 'Jordan', at: '2026-12-15T14:00:00Z' },
      ],
    };
    mockApi({
      ...SHELL, '/auth/session': signedIn({ permissions: ['account.manage', 'support.manage'] }),
      '/support/contact-options': OPTIONS, [`/admin/support/tickets/${TICKET.number}`]: ticket,
    });
    renderAt(`/admin/support/${TICKET.number}`);
    expect(await screen.findByRole('heading', { name: 'Wrong size sent' })).toBeInTheDocument();
    expect(screen.getByText('Internal note')).toBeInTheDocument();
    expect(screen.getByText('Jordan changed priority from Normal to High')).toBeInTheDocument();
    // Staff without customer or order permissions get no links to pages they can't open.
    expect(screen.queryByRole('link', { name: 'Customer record' })).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Save changes' })).toBeDisabled();
  });
});
