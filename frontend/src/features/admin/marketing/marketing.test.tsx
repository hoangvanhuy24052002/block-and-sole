import { QueryClientProvider } from '@tanstack/react-query';
import { render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { createMemoryRouter } from 'react-router';
import { RouterProvider } from 'react-router/dom';
import { beforeEach, describe, expect, it } from 'vitest';
import { createQueryClient } from '@/app/queryClient';
import { routes } from '@/app/router';
import { useToasts } from '@/components/ui/toast-store';
import { toBlocks } from '@/features/site/content';
import { SITE, mockApi, problem, signedIn } from '@/test/apiMock';
import { moveId, type OfferPage, type SectionView, type SettingsView } from './types';

const MARKETER = signedIn({
  firstName: 'Dana', lastName: 'Admin', mfa: 'VERIFIED',
  permissions: ['account.manage', 'pricing.manage', 'content.manage', 'settings.manage'],
});

const COUPONS: OfferPage = {
  items: [
    { id: 5, code: 'SPRING20', type: 'PERCENT', value: 20, status: 'LIVE', timesUsed: 3, totalLimit: 100, paidUses: 3,
      membersOnly: true, stackable: false, version: 1 },
    { id: 6, code: 'BOGO', type: 'BUY_X_GET_Y', value: 100, buyQuantity: 2, getQuantity: 1, status: 'SCHEDULED',
      startsAt: '2027-01-01T05:00:00Z', timesUsed: 0, paidUses: 0, membersOnly: false, stackable: true, version: 0 },
  ],
  page: 1, pageSize: 25, total: 2,
};

const SECTIONS: SectionView[] = [
  { id: 1, key: 'home-hero', type: 'HERO', position: 1, visible: true, status: 'LIVE', headline: 'Step into what’s next.',
    deletable: true, version: 0 },
  { id: 2, key: 'rail-new-arrivals', type: 'NEW_ARRIVALS', position: 5, visible: true, status: 'LIVE',
    headline: 'New arrivals', deletable: false, version: 0 },
];

const SETTINGS: SettingsView = {
  settings: [
    { key: 'store.name', group: 'store', kind: 'TEXT', value: 'Block & Sole', description: 'Store name', required: true,
      maxLength: 60, version: 0 },
    { key: 'store.currency', group: 'store', kind: 'READ_ONLY', value: 'CAD', description: 'Currency', required: true,
      maxLength: 100, version: 0 },
    { key: 'social.instagram', group: 'social', kind: 'URL', value: '', description: 'Instagram page', required: false,
      maxLength: 300, version: 0 },
  ],
  integrations: {
    paymentConfigured: true, paymentMode: 'TEST', paymentWebhookConfigured: false, emailConfigured: true,
    emailFrom: 'Block & Sole <no-reply@blockandsole.ca>', emailFailedLastWeek: 0, emailWaitingOverHour: 0, imageStorage: 'LOCAL',
    refundsFailed: 0, refundsFailedOrders: [],
  },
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

const toasts = () => useToasts.getState().toasts.map((t) => t.message);

beforeEach(() => {
  useToasts.setState({ toasts: [] });
});

describe('coupons and promotions', () => {
  it('lists coupons with their offer, status and uses under a Marketing group', async () => {
    mockApi({ '/auth/session': MARKETER, '/admin/coupons': COUPONS });
    renderAt('/admin/coupons');
    const table = await screen.findByRole('table', { name: 'Coupons' });
    expect(within(table).getByRole('link', { name: 'SPRING20' })).toHaveAttribute('href', '/admin/coupons/5');
    expect(within(table).getByText('20% off')).toBeInTheDocument();
    expect(within(table).getByText('Buy 2, get 1 free')).toBeInTheDocument();
    expect(within(table).getByText('3 of 100')).toBeInTheDocument();
    expect(within(table).getByText('Scheduled')).toBeInTheDocument();
    const nav = screen.getAllByRole('navigation', { name: 'Admin' })[0];
    if (!nav) throw new Error('no admin navigation');
    for (const name of ['Coupons', 'Promotions', 'Homepage', 'Help & footer', 'Settings']) {
      expect(within(nav).getByRole('link', { name })).toBeInTheDocument();
    }
    expect(within(nav).getByText('Marketing')).toBeInTheDocument();
  });

  it('checks a new coupon before sending it and shows server field errors', async () => {
    mockApi({
      '/auth/session': MARKETER,
      '/admin/offer-targets': [{ type: 'BRAND', id: 3, name: 'Northline' }],
      '/admin/coupons': () => problem(400, 'VALIDATION_FAILED', 'Some fields are not valid.',
        [{ field: 'code', code: 'DUPLICATE', message: 'Another coupon already uses this code.' }]),
    });
    renderAt('/admin/coupons/new');
    const user = userEvent.setup();
    await screen.findByRole('heading', { name: 'New coupon', level: 1 });
    await user.selectOptions(screen.getByLabelText(/^Type/), 'BUY_X_GET_Y');
    await user.click(screen.getByRole('button', { name: 'Save' }));
    expect(await screen.findByText('Use 3 to 40 letters, digits or hyphens.')).toBeInTheDocument();
    expect(screen.getAllByText('This field is required.').length).toBeGreaterThan(1);

    await user.type(screen.getByLabelText(/^Code/), 'SPRING20');
    await user.type(screen.getByLabelText(/^Description/), '20% off');
    await user.selectOptions(screen.getByLabelText(/^Type/), 'PERCENT');
    // Limit it to a brand with the picker.
    await user.click(await screen.findByRole('button', { name: 'Include Northline' }));
    expect(screen.getByRole('button', { name: 'Remove Northline' })).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Save' }));
    expect(await screen.findByText('Another coupon already uses this code.')).toBeInTheDocument();
  });
});

describe('homepage', () => {
  it('lists sections in order, protects product lists from deletion and saves a new order', async () => {
    const calls = mockApi({
      '/auth/session': MARKETER,
      '/admin/content/sections': SECTIONS,
      '/admin/content/sections/order': [SECTIONS[1], SECTIONS[0]],
    });
    renderAt('/admin/homepage');
    const user = userEvent.setup();
    const list = await screen.findByRole('list', { name: 'Homepage sections in order' });
    expect(within(list).getByRole('button', { name: 'Delete Step into what’s next.' })).toBeInTheDocument();
    expect(within(list).queryByRole('button', { name: 'Delete New arrivals' })).not.toBeInTheDocument();
    expect(within(list).getByRole('button', { name: 'Move Step into what’s next. up' })).toBeDisabled();

    await user.click(within(list).getByRole('button', { name: 'Move New arrivals up' }));
    await waitFor(() => expect(toasts()).toContain('Order saved.'));
    expect(calls.some((c) => c.pathname === '/api/v1/admin/content/sections/order')).toBe(true);

    await user.click(screen.getByRole('button', { name: 'Add a section' }));
    const dialog = await screen.findByRole('dialog', { name: 'Add a section' });
    expect(within(dialog).getByRole('button', { name: /Hero/ })).toBeDisabled();
  });
});

describe('settings', () => {
  it('warns about refunds that failed and links their orders', async () => {
    mockApi({ '/auth/session': MARKETER, '/admin/pages': [], '/admin/settings': { ...SETTINGS,
      integrations: { ...SETTINGS.integrations, refundsFailed: 1, refundsFailedOrders: ['BS-TEST0001'] } } });
    renderAt('/admin/settings');
    expect(await screen.findByText(/1 refund did not go through/)).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'BS-TEST0001' })).toHaveAttribute('href', '/admin/orders/BS-TEST0001');
  });

  it('shows service status without secrets and checks values before saving', async () => {
    mockApi({ '/auth/session': MARKETER, '/admin/settings': SETTINGS, '/admin/pages': [] });
    renderAt('/admin/settings');
    const user = userEvent.setup();
    expect(await screen.findByText('Connected in test mode.')).toBeInTheDocument();
    expect(screen.getByText(/Not set up. Orders confirm only/)).toBeInTheDocument();
    expect(screen.getByLabelText('Currency')).toHaveAttribute('readonly');

    await user.click(screen.getByRole('button', { name: 'Save settings' }));
    expect(toasts()).toContain('Nothing has changed.');
    await user.type(screen.getByLabelText('Instagram'), 'http://example.com');
    await user.click(screen.getByRole('button', { name: 'Save settings' }));
    expect(await screen.findByText('Use an address starting with https://')).toBeInTheDocument();
  });
});

describe('help pages', () => {
  it('shows a policy page as a draft until it is reviewed, as plain text', async () => {
    mockApi({
      '/auth/session': { authenticated: false },
      '/site': SITE,
      '/content/pages/returns': {
        slug: 'returns', title: 'Returns', legalReviewed: false, updatedAt: '2026-12-10T12:00:00Z',
        body: 'Intro line.\n\n## How to return\n- Unworn\n- Within 30 days\n\n<b>not bold</b>',
      },
    });
    renderAt('/help/returns');
    expect(await screen.findByRole('heading', { name: 'Returns', level: 1 })).toBeInTheDocument();
    expect(screen.getByRole('note')).toHaveTextContent('DRAFT: needs legal review');
    expect(screen.getByRole('heading', { name: 'How to return', level: 2 })).toBeInTheDocument();
    expect(screen.getByText('Within 30 days')).toBeInTheDocument();
    expect(screen.getByText('<b>not bold</b>')).toBeInTheDocument();
  });

  it('splits page text into headings, lists and paragraphs, and moves ids for reordering', () => {
    expect(toBlocks('A\nB\n\n## H\n- x\n- y\nC')).toEqual([
      { kind: 'paragraph', text: 'A B' },
      { kind: 'heading', text: 'H' },
      { kind: 'list', items: ['x', 'y'] },
      { kind: 'paragraph', text: 'C' },
    ]);
    expect(moveId([1, 2, 3], 2, -1)).toEqual([1, 3, 2]);
    expect(moveId([1, 2, 3], 0, 1)).toEqual([2, 1, 3]);
  });
});
