import { Link } from 'react-router';
import { useTranslation } from 'react-i18next';
import {
  AlertTriangle, ArrowDownRight, ArrowUpRight, Box, CircleDollarSign, PackageX, Receipt, RotateCcw, ShoppingBag, Store,
  Truck, UserPlus, type LucideIcon,
} from 'lucide-react';
import { Skeleton } from '@/components/ui/States';
import { cn } from '@/lib/cn';
import { useSession } from '@/features/auth/queries';
import { AdminPageHeader, LoadError, Panel } from '@/features/admin/components';
import { hasPermission } from '@/features/admin/access';
import { formatMoney } from '@/features/admin/products/options';
import { useDashboard } from '@/features/admin/analytics/queries';
import { change } from '@/features/admin/analytics/range';
import { RangePicker } from '@/features/admin/analytics/RangePicker';
import { useRangeParams } from '@/features/admin/analytics/useRangeParams';
import { SalesChart } from '@/features/admin/analytics/SalesChart';
import { formatBucket } from '@/features/admin/analytics/format';
import type { Dashboard, Kpi, KpiKey } from '@/features/admin/analytics/types';

const ICONS: Record<string, LucideIcon> = {
  netSales: CircleDollarSign, orders: ShoppingBag, averageOrder: Receipt, units: Box, newCustomers: UserPlus,
  toFulfil: Truck, pickupsWaiting: Store, lowStock: AlertTriangle, outOfStock: PackageX, refunds: RotateCcw,
};
const TONES: Record<string, string> = {
  netSales: 'bg-moss-soft', orders: 'bg-curb-soft', averageOrder: 'bg-offwhite', units: 'bg-offwhite', newCustomers: 'bg-moss-soft',
  toFulfil: 'bg-curb-soft', pickupsWaiting: 'bg-offwhite', lowStock: 'bg-curb-soft', outOfStock: 'bg-brick-soft', refunds: 'bg-brick-soft',
};
/** Where a work card leads, and the permission that page needs. */
const LINKS: Record<string, [string, string]> = {
  toFulfil: ['/admin/orders', 'order.view'],
  pickupsWaiting: ['/admin/pickups', 'pickup.manage'],
  lowStock: ['/admin/stock?status=LOW', 'stock.view'],
  outOfStock: ['/admin/stock?status=OUT', 'stock.view'],
};
/** For these a rise is bad news, so the change is shown in the warning colour. */
const LOWER_IS_BETTER = new Set(['refunds']);

/** /admin/dashboard: where admins land. Sales for the chosen period against the one before, and the work waiting now. */
export function DashboardPage() {
  const { t } = useTranslation();
  const { range, setRange } = useRangeParams();
  const dashboard = useDashboard(range);
  const d = dashboard.data;
  return (
    <div className="grid gap-6 [&>*]:min-w-0">
      <AdminPageHeader title={t('admin.dashboard.title')}
        description={d ? t('admin.dashboard.comparing', {
          from: formatBucket(d.range.from, 'DAY', true), to: formatBucket(d.range.to, 'DAY', true),
          previousFrom: formatBucket(d.range.previousFrom, 'DAY', true), previousTo: formatBucket(d.range.previousTo, 'DAY', true),
        }) : t('admin.dashboard.intro')}
        actions={<RangePicker key={d ? `${d.range.from}:${d.range.to}` : 'loading'} current={d?.range} onChange={setRange} />} />
      {dashboard.isPending ? (
        <div aria-busy="true" className="grid gap-4">
          <div className="grid grid-cols-2 gap-4 lg:grid-cols-5">{[0, 1, 2, 3, 4].map((n) => <Skeleton key={n} className="h-32" />)}</div>
          <Skeleton className="h-72" />
        </div>
      ) : dashboard.isError ? (
        <LoadError error={dashboard.error} onRetry={() => void dashboard.refetch()} />
      ) : (
        <Body data={dashboard.data} />
      )}
    </div>
  );
}

function Body({ data }: { data: Dashboard }) {
  const { t } = useTranslation();
  return (
    <>
      <section aria-labelledby="kpi-sales">
        <h2 id="kpi-sales" className="sr-only">{t('admin.dashboard.salesRow')}</h2>
        <ul className="grid grid-cols-2 gap-4 md:grid-cols-3 xl:grid-cols-5">
          {data.sales.map((kpi) => <KpiCard key={kpi.key} kpi={kpi} />)}
        </ul>
      </section>
      <section aria-labelledby="kpi-work">
        <h2 id="kpi-work" className="sr-only">{t('admin.dashboard.workRow')}</h2>
        <ul className="grid grid-cols-2 gap-4 md:grid-cols-3 xl:grid-cols-5">
          {data.work.map((kpi) => <KpiCard key={kpi.key} kpi={kpi} threshold={data.lowStockThreshold} />)}
        </ul>
      </section>
      <Panel><SalesChart chart={data.chart} /></Panel>
      <div className="grid gap-6 lg:grid-cols-2 [&>*]:min-w-0">
        <TopProducts data={data} />
        <LowStock data={data} />
      </div>
    </>
  );
}

function KpiCard({ kpi, threshold }: { kpi: Kpi; threshold?: number }) {
  const { t } = useTranslation();
  const { data: session } = useSession();
  const Icon = ICONS[kpi.key] ?? Box;
  const pct = change(kpi.value, kpi.previous);
  const good = pct === undefined || pct === 0 ? undefined : (pct > 0) !== LOWER_IS_BETTER.has(kpi.key);
  const value = kpi.value === undefined ? t('admin.dashboard.notAvailable')
    : kpi.kind === 'MONEY' ? formatMoney(kpi.value) : kpi.value.toLocaleString('en-CA');
  const link = LINKS[kpi.key];
  const label = t(`admin.dashboard.kpi.${kpi.key as KpiKey}`, { threshold: threshold ?? 0 });
  return (
    <li className={cn('grid content-start gap-2 rounded-card border border-line p-4', TONES[kpi.key] ?? 'bg-paper')}>
      <div className="flex items-start justify-between gap-2">
        <span className="grid size-9 place-items-center rounded-full bg-paper"><Icon className="size-5" aria-hidden="true" /></span>
        {kpi.previous !== undefined && (
          pct === undefined ? (
            <span className="text-xs text-steel">{t('admin.dashboard.noComparison')}</span>
          ) : (
            <span className={cn('inline-flex items-center gap-0.5 rounded-full bg-paper px-2 py-0.5 text-xs font-semibold tabular-nums',
              good === undefined ? 'text-steel' : good ? 'text-moss' : 'text-brick')}>
              {pct >= 0 ? <ArrowUpRight className="size-3.5" aria-hidden="true" /> : <ArrowDownRight className="size-3.5" aria-hidden="true" />}
              <span className="sr-only">{pct >= 0 ? t('admin.dashboard.up') : t('admin.dashboard.down')}</span>
              {Math.abs(pct).toFixed(Math.abs(pct) < 10 ? 1 : 0)}%
            </span>
          )
        )}
      </div>
      <p className="font-display text-2xl font-extrabold tabular-nums">{value}</p>
      <p className="text-sm font-medium">{label}</p>
      {kpi.previous !== undefined && (
        <p className="text-xs text-steel">{t('admin.dashboard.previous', {
          value: kpi.kind === 'MONEY' ? formatMoney(kpi.previous) : kpi.previous.toLocaleString('en-CA') })}</p>
      )}
      {link && hasPermission(session?.user, link[1]) && (
        <Link to={link[0]} className="justify-self-start text-xs font-semibold underline underline-offset-2">{t('admin.dashboard.open')}</Link>
      )}
    </li>
  );
}

function TopProducts({ data }: { data: Dashboard }) {
  const { t } = useTranslation();
  return (
    <Panel>
      <h2 className="px-4 pt-4 font-display text-lg font-bold">{t('admin.dashboard.topProducts')}</h2>
      {data.topProducts.length === 0 ? (
        <p className="p-4 text-sm text-steel">{t('admin.dashboard.noSales')}</p>
      ) : (
        <div className="overflow-x-auto" tabIndex={0} role="region" aria-label={t('admin.dashboard.topProducts')}>
          <table className="w-full min-w-[28rem] text-left text-sm">
            <caption className="sr-only">{t('admin.dashboard.topProducts')}</caption>
            <thead className="border-b border-line text-steel">
              <tr>
                <th scope="col" className="px-4 py-3 font-semibold">{t('admin.dashboard.product')}</th>
                <th scope="col" className="px-3 py-3 text-right font-semibold">{t('admin.dashboard.unitsSold')}</th>
                <th scope="col" className="px-4 py-3 text-right font-semibold">{t('admin.dashboard.itemSales')}</th>
              </tr>
            </thead>
            <tbody>
              {data.topProducts.map((p) => (
                <tr key={p.productId} className="border-b border-line last:border-0">
                  <td className="px-4 py-2">
                    <div className="flex items-center gap-3">
                      <Thumb src={p.image} />
                      <span><span className="font-semibold">{p.name}</span><span className="block text-steel">{p.brand}</span></span>
                    </div>
                  </td>
                  <td className="px-3 py-2 text-right tabular-nums">{p.units}</td>
                  <td className="px-4 py-2 text-right font-semibold tabular-nums">{formatMoney(p.sales)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </Panel>
  );
}

function LowStock({ data }: { data: Dashboard }) {
  const { t } = useTranslation();
  return (
    <Panel>
      <h2 className="px-4 pt-4 font-display text-lg font-bold">{t('admin.dashboard.lowStock')}</h2>
      {data.lowStock.length === 0 ? (
        <p className="p-4 text-sm text-steel">{t('admin.dashboard.stockFine')}</p>
      ) : (
        <ul className="grid">
          {data.lowStock.map((item) => (
            <li key={item.sku} className="flex items-center justify-between gap-3 border-b border-line px-4 py-2 text-sm last:border-0">
              <div className="flex min-w-0 items-center gap-3">
                <Thumb src={item.image} />
                <span className="min-w-0">
                  <span className="block truncate font-semibold">{item.name}</span>
                  <span className="block text-steel">{item.brand} · {t('admin.dashboard.size', { size: item.size })} · <span className="font-mono">{item.sku}</span></span>
                </span>
              </div>
              <span className={cn('shrink-0 font-semibold tabular-nums', item.available === 0 ? 'text-brick' : 'text-ink')}>
                {item.available === 0 ? t('admin.dashboard.out') : t('admin.dashboard.left', { count: item.available })}
              </span>
            </li>
          ))}
        </ul>
      )}
    </Panel>
  );
}

function Thumb({ src }: { src?: string }) {
  return src
    ? <img src={src} alt="" width={40} height={40} loading="lazy" className="size-10 shrink-0 rounded-control bg-offwhite object-cover" />
    : <span aria-hidden="true" className="size-10 shrink-0 rounded-control bg-offwhite" />;
}
