import { QueryClientProvider } from '@tanstack/react-query';
import { render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { createMemoryRouter } from 'react-router';
import { RouterProvider } from 'react-router/dom';
import { beforeEach, describe, expect, it } from 'vitest';
import { createQueryClient } from '@/app/queryClient';
import { routes } from '@/app/router';
import { useToasts } from '@/components/ui/toast-store';
import { mockApi, problem, signedIn } from '@/test/apiMock';
import { changedFields, slugify } from './format';
import type { AdminBrand, AdminCategory, AuditEntry, ModerationReview, Paged } from './types';

const ADMIN = signedIn({
  firstName: 'Dana', lastName: 'Admin', mfa: 'VERIFIED',
  permissions: ['account.manage', 'product.manage', 'review.moderate', 'audit.view'],
});

const BRAND: AdminBrand = {
  id: 3, slug: 'northline', name: 'Northline', description: 'Trail and road.', featured: true, active: true,
  productCount: 4, liveProductCount: 2, version: 1, updatedAt: '2026-12-10T17:00:00Z',
};
const EMPTY_BRAND: AdminBrand = { ...BRAND, id: 4, slug: 'kerbline', name: 'Kerbline', featured: false, productCount: 0, liveProductCount: 0 };
const brandPage = (items: AdminBrand[]): Paged<AdminBrand> => ({ items, page: 1, pageSize: 25, total: items.length });

const REVIEW: ModerationReview = {
  id: 11, productName: 'Northline Ridge', productSlug: 'northline-ridge', rating: 1, title: 'Visit my shop',
  body: 'Cheaper pairs at example dot com.', author: 'Sam S.', status: 'PUBLISHED', openReports: 2,
  createdAt: '2026-12-09T12:00:00Z',
  reports: [
    { reason: 'SPAM', createdAt: '2026-12-10T12:00:00Z', resolved: false },
    { reason: 'OTHER', note: 'Link to another store', createdAt: '2026-12-10T13:00:00Z', resolved: false },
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

describe('admin access', () => {
  it('turns away accounts without admin permissions', async () => {
    mockApi({ '/auth/session': signedIn() });
    renderAt('/admin');
    expect(await screen.findByRole('heading', { name: 'No access' })).toBeInTheDocument();
  });

  it('sends staff who still owe the two-step code to that step', async () => {
    mockApi({ '/auth/session': signedIn({ mfa: 'CODE_REQUIRED', permissions: [] }) });
    const router = renderAt('/admin/brands');
    await screen.findByRole('heading', { level: 1 });
    expect(router.state.location.pathname).toBe('/sign-in/two-step');
    expect(router.state.location.search).toBe(`?next=${encodeURIComponent('/admin/brands')}`);
  });

  it('shows only the pages a moderator may use and opens the first one', async () => {
    mockApi({
      '/auth/session': signedIn({ mfa: 'VERIFIED', permissions: ['account.manage', 'review.moderate'] }),
      '/admin/reviews': { items: [], page: 1, pageSize: 20, total: 0 },
    });
    const router = renderAt('/admin');
    expect(await screen.findByRole('heading', { name: 'Reviews', level: 1 })).toBeInTheDocument();
    expect(router.state.location.pathname).toBe('/admin/reviews');
    const nav = screen.getAllByRole('navigation', { name: 'Admin' })[0];
    if (!nav) throw new Error('no admin navigation');
    expect(within(nav).getByRole('link', { name: 'Reviews' })).toBeInTheDocument();
    expect(within(nav).queryByRole('link', { name: 'Brands' })).not.toBeInTheDocument();
    expect(await screen.findByText('No reported reviews. Nothing to do.')).toBeInTheDocument();
  });
});

describe('brands', () => {
  it('lists brands and adds one with a web address made from its name', async () => {
    // The mock answers by path, so the POST and the list share this route.
    const calls = mockApi({
      '/auth/session': ADMIN,
      '/admin/brands': () => brandPage([BRAND, EMPTY_BRAND]),
    });
    renderAt('/admin/brands');
    const user = userEvent.setup();
    const table = await screen.findByRole('table', { name: 'Brands' });
    expect(within(table).getByText('2 live of 4')).toBeInTheDocument();
    // Only a brand without products can be deleted.
    expect(within(table).queryByRole('button', { name: 'Delete Northline' })).not.toBeInTheDocument();
    expect(within(table).getByRole('button', { name: 'Delete Kerbline' })).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Add brand' }));
    const dialog = await screen.findByRole('dialog', { name: 'Add brand' });
    await user.type(within(dialog).getByLabelText(/^Name/), 'Côte & Co');
    expect(within(dialog).getByLabelText(/^Web address/)).toHaveValue('cote-and-co');
    await user.click(within(dialog).getByRole('button', { name: 'Save' }));
    await screen.findByRole('table', { name: 'Brands' });
    const post = calls.filter((u) => u.pathname === '/api/v1/admin/brands');
    expect(post.length).toBeGreaterThan(1);
    expect(useToasts.getState().toasts.map((t) => t.message)).toContain('Côte & Co saved.');
  });

  it('explains a stale edit instead of overwriting', async () => {
    mockApi({
      '/auth/session': ADMIN,
      '/admin/brands': brandPage([BRAND]),
      '/admin/brands/3': () => problem(409, 'STALE_VERSION', 'Someone else changed this.'),
    });
    renderAt('/admin/brands');
    const user = userEvent.setup();
    await user.click(await screen.findByRole('button', { name: 'Edit Northline' }));
    const dialog = await screen.findByRole('dialog', { name: 'Edit brand' });
    await user.click(within(dialog).getByLabelText(/Active/));
    expect(within(dialog).getByRole('status')).toHaveTextContent('2 live products will leave the shop');
    await user.click(within(dialog).getByRole('button', { name: 'Save' }));
    expect(await within(dialog).findByRole('alert')).toHaveTextContent('Someone else saved a change');
  });
});

describe('categories', () => {
  const tree: AdminCategory[] = [
    { id: 1, slug: 'men', path: 'men', name: 'Men', position: 0, featured: false, active: true, productCount: 0, childCount: 2, version: 0, updatedAt: '2026-12-10T17:00:00Z' },
    { id: 2, parentId: 1, slug: 'running', path: 'men/running', name: 'Running', position: 0, featured: false, active: true, productCount: 5, childCount: 0, version: 0, updatedAt: '2026-12-10T17:00:00Z' },
    { id: 3, parentId: 1, slug: 'trail', path: 'men/trail', name: 'Trail', position: 1, featured: false, active: false, productCount: 0, childCount: 0, version: 0, updatedAt: '2026-12-10T17:00:00Z' },
  ];

  it('shows the tree and moves a sub-category up with a button', async () => {
    const calls = mockApi({
      '/auth/session': ADMIN,
      '/admin/categories': tree,
      '/admin/categories/3/move': [tree[0], tree[2], tree[1]],
    });
    renderAt('/admin/categories');
    const user = userEvent.setup();
    // Departments start folded.
    await user.click(await screen.findByRole('button', { name: 'Show the 2 sub-categories of Men' }));
    const subs = screen.getByRole('list', { name: 'Sub-categories of Men' });
    expect(within(subs).getByText('/men/running')).toBeInTheDocument();
    // The first sibling cannot move up; an empty category can be deleted, a used one cannot.
    expect(screen.getByRole('button', { name: 'Move Running up' })).toBeDisabled();
    expect(screen.queryByRole('button', { name: 'Delete Running' })).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Delete Trail' })).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Move Trail up' }));
    expect(calls.some((u) => u.pathname === '/api/v1/admin/categories/3/move')).toBe(true);
    expect(useToasts.getState().toasts.map((t) => t.message)).toContain('Trail moved up.');
  });
});

describe('review moderation', () => {
  it('needs a reason to hide a reported review', async () => {
    let hidden = false;
    mockApi({
      '/auth/session': ADMIN,
      '/admin/reviews': () => ({ items: hidden ? [] : [REVIEW], page: 1, pageSize: 20, total: hidden ? 0 : 1 }),
      '/admin/reviews/11/hide': () => {
        hidden = true;
        return new Response(null, { status: 204 });
      },
    });
    renderAt('/admin/reviews');
    const user = userEvent.setup();
    expect(await screen.findByText('Cheaper pairs at example dot com.')).toBeInTheDocument();
    expect(screen.getByText('Spam or advertising')).toBeInTheDocument();
    expect(screen.getByText('“Link to another store”')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Hide review' }));
    const dialog = await screen.findByRole('dialog', { name: 'Hide this review' });
    await user.click(within(dialog).getByRole('button', { name: 'Hide review' }));
    expect(within(dialog).getByText('Enter a reason.')).toBeInTheDocument();
    expect(hidden).toBe(false);

    await user.type(within(dialog).getByLabelText(/^Reason/), 'Links to another shop');
    await user.click(within(dialog).getByRole('button', { name: 'Hide review' }));
    expect(await screen.findByText('No reported reviews. Nothing to do.')).toBeInTheDocument();
    expect(hidden).toBe(true);
  });
});

describe('audit log', () => {
  it('shows who changed what, with the fields before and after', async () => {
    const entry: AuditEntry = {
      id: 9, occurredAt: '2026-12-12T15:30:00Z', actorId: 7, actorName: 'Dana Admin', action: 'brand.update',
      entityType: 'brand', entityId: '3', summary: 'Edited brand Northline',
      before: { name: 'Northline', active: true, description: 'Old' }, after: { name: 'Northline', active: false, description: 'Old' },
    };
    mockApi({
      '/auth/session': ADMIN,
      '/admin/audit': { items: [entry], page: 1, pageSize: 25, total: 1 },
      '/admin/audit/entity-types': ['brand', 'category'],
    });
    renderAt('/admin/audit');
    const user = userEvent.setup();
    expect(await screen.findByText('Edited brand Northline')).toBeInTheDocument();
    expect(within(screen.getByRole('table', { name: 'Audit log' })).getByText('Dana Admin')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Show changes' }));
    const changes = screen.getByRole('table', { name: 'Changes: Edited brand Northline' });
    // Only the field that changed is listed.
    expect(within(changes).getByRole('rowheader', { name: 'active' })).toBeInTheDocument();
    expect(within(changes).queryByRole('rowheader', { name: 'name' })).not.toBeInTheDocument();
  });
});

describe('admin helpers', () => {
  it('makes web addresses the server accepts', () => {
    expect(slugify('  Air Max 90 ')).toBe('air-max-90');
    expect(slugify('Côte & Co!!')).toBe('cote-and-co');
    expect(slugify('---')).toBe('');
  });

  it('lists only changed fields, and every field for creations', () => {
    expect(changedFields({ a: 1, b: 2 }, { a: 1, b: 3 })).toEqual([{ field: 'b', before: 2, after: 3 }]);
    expect(changedFields(undefined, { a: 1 })).toEqual([{ field: 'a', before: undefined, after: 1 }]);
    // Absent keys (Jackson leaves out nulls) read as empty.
    expect(changedFields({ a: 'x' }, {})).toEqual([{ field: 'a', before: 'x', after: null }]);
  });
});
