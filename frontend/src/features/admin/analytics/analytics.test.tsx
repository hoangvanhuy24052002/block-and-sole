import { QueryClientProvider } from '@tanstack/react-query';
import { render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { createMemoryRouter } from 'react-router';
import { RouterProvider } from 'react-router/dom';
import { describe, expect, it } from 'vitest';
import { createQueryClient } from '@/app/queryClient';
import { routes } from '@/app/router';
import { mockApi, signedIn } from '@/test/apiMock';
import { axis, formatCell, niceCeil } from './format';
import { addDays, change, presetOf, presetRange, todayIn } from './range';
import type { Dashboard, Report } from './types';

const ADMIN = signedIn({ firstName: 'Dana', mfa: 'VERIFIED', permissions: ['account.manage', 'analytics.view', 'order.view', 'stock.view'] });
const RANGE = { from: '2026-11-16', to: '2026-12-15', previousFrom: '2026-10-17', previousTo: '2026-11-15', timeZone: 'America/Toronto' };

const DASHBOARD: Dashboard = {
  range: RANGE,
  sales: [
    { key: 'netSales', kind: 'MONEY', value: 1200, previous: 1000 },
    { key: 'orders', kind: 'COUNT', value: 12, previous: 12 },
    { key: 'averageOrder', kind: 'MONEY', value: 100, previous: 80 },
    { key: 'units', kind: 'COUNT', value: 14, previous: 0 },
    { key: 'newCustomers', kind: 'COUNT', value: 5, previous: 4 },
  ],
  work: [
    { key: 'toFulfil', kind: 'COUNT', value: 3 },
    { key: 'pickupsWaiting', kind: 'COUNT', value: 1 },
    { key: 'lowStock', kind: 'COUNT', value: 4 },
    { key: 'outOfStock', kind: 'COUNT', value: 2 },
    { key: 'refunds', kind: 'MONEY', value: 60, previous: 40 },
  ],
  chart: { bucket: 'DAY', points: [{ start: '2026-12-14', netSales: 700, orders: 7 }, { start: '2026-12-15', netSales: 500, orders: 5 }] },
  topProducts: [{ productId: 1, name: 'Ridge Runner', brand: 'Northline', units: 6, sales: 720 }],
  lowStock: [{ productId: 2, name: 'Court Low', brand: 'Kerbline', size: '10', sku: 'KL-10', available: 0 }],
  lowStockThreshold: 3,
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

describe('analytics helpers', () => {
  it('counts days in the store time zone', () => {
    // 03:00 UTC on Dec 16 is still Dec 15 in Toronto.
    const now = new Date('2026-12-16T03:00:00Z');
    expect(todayIn('America/Toronto', now)).toBe('2026-12-15');
    expect(presetRange('7d', 'America/Toronto', now)).toEqual({ from: '2026-12-09', to: '2026-12-15' });
    expect(presetRange('month', 'America/Toronto', now)).toEqual({ from: '2026-12-01', to: '2026-12-15' });
    expect(presetOf('2026-11-16', '2026-12-15', 'America/Toronto', now)).toBe('30d');
    expect(presetOf('2026-11-01', '2026-11-02', 'America/Toronto', now)).toBe('custom');
    expect(addDays('2026-03-01', -1)).toBe('2026-02-28');
  });

  it('works out changes and axis steps', () => {
    expect(change(120, 100)).toBeCloseTo(20);
    expect(change(5, 0)).toBeUndefined();
    expect(change(undefined, 3)).toBeUndefined();
    expect(niceCeil(730)).toBe(1000);
    expect(niceCeil(180)).toBe(200);
    expect(niceCeil(0)).toBe(0);
    expect(axis([3859.97, 10])).toEqual({ min: 0, max: 4000, ticks: [0, 1000, 2000, 3000, 4000] });
    expect(axis([500, -120])).toEqual({ min: -200, max: 600, ticks: [-200, 0, 200, 400, 600] });
    expect(axis([])).toEqual({ min: 0, max: 25, ticks: [0, 25] });
  });

  it('formats report cells by kind', () => {
    expect(formatCell(1234.5, { key: 'a', label: 'A', kind: 'MONEY' })).toBe('$1,234.50');
    expect(formatCell(12.345, { key: 'a', label: 'A', kind: 'PERCENT' })).toBe('12.3%');
    expect(formatCell(null, { key: 'a', label: 'A', kind: 'COUNT' })).toBe('—');
  });
});

describe('dashboard', () => {
  it('is where admins land, with both KPI rows and their change', async () => {
    mockApi({ '/auth/session': ADMIN, '/admin/dashboard': DASHBOARD });
    const router = renderAt('/admin');
    expect(await screen.findByRole('heading', { name: 'Dashboard', level: 1 })).toBeInTheDocument();
    expect(router.state.location.pathname).toBe('/admin/dashboard');

    const sales = await screen.findByRole('region', { name: 'Sales' });
    expect(within(sales).getAllByRole('listitem')).toHaveLength(5);
    expect(within(sales).getByText('$1,200.00')).toBeInTheDocument();
    expect(within(sales).getByText('20%')).toBeInTheDocument();
    expect(within(sales).getByText('No earlier figure')).toBeInTheDocument();

    const work = screen.getByRole('region', { name: 'Work waiting' });
    expect(within(work).getByText('Low-stock sizes (≤ 3)')).toBeInTheDocument();
    expect(within(work).getAllByRole('link', { name: 'Open' })).toHaveLength(3);
    expect(screen.getByText('Ridge Runner')).toBeInTheDocument();
    expect(screen.getByText('Out')).toBeInTheDocument();
  });

  it('shows the chart as a table on request', async () => {
    mockApi({ '/auth/session': ADMIN, '/admin/dashboard': DASHBOARD });
    renderAt('/admin/dashboard');
    const user = userEvent.setup();
    await user.click(await screen.findByRole('button', { name: 'Show table' }));
    const table = screen.getByRole('table', { name: 'Net sales' });
    expect(within(table).getByText('$700.00')).toBeInTheDocument();
    expect(within(table).getAllByRole('row')).toHaveLength(3);
  });

  it('sends a custom range to the server', async () => {
    const calls = mockApi({ '/auth/session': ADMIN, '/admin/dashboard': DASHBOARD });
    renderAt('/admin/dashboard');
    const user = userEvent.setup();
    await user.selectOptions(await screen.findByRole('combobox', { name: 'Period' }), 'custom');
    await user.click(screen.getByRole('button', { name: 'Apply' }));
    expect(calls.some((c) => c.pathname === '/api/v1/admin/dashboard' && c.searchParams.get('from') === '2026-11-16')).toBe(true);
  });
});

describe('analytics reports', () => {
  it('shows a report table with totals and its notes', async () => {
    const report: Report = {
      key: 'products', title: 'Sales by product', range: RANGE, columns: [
        { key: 'product', label: 'Product', kind: 'TEXT' }, { key: 'units', label: 'Units', kind: 'COUNT' },
        { key: 'sales', label: 'Item sales', kind: 'MONEY' }],
      rows: [{ product: 'Ridge Runner', units: 6, sales: 720 }], totals: { units: 6, sales: 720 }, notes: ['Item sales are after discounts.'],
    };
    mockApi({ '/auth/session': ADMIN, '/admin/analytics': [{ key: 'sales', title: 'Sales over time', grouped: true },
      { key: 'products', title: 'Sales by product', grouped: false }], '/admin/analytics/products': report });
    renderAt('/admin/analytics?report=products');
    const table = await screen.findByRole('table', { name: 'Sales by product' });
    expect(within(table).getByText('Ridge Runner')).toBeInTheDocument();
    expect(within(table).getByText('Total')).toBeInTheDocument();
    expect(screen.getByText('Item sales are after discounts.')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Download CSV' })).toBeInTheDocument();
    expect(screen.queryByRole('combobox', { name: 'Group by' })).not.toBeInTheDocument();
  });
});
