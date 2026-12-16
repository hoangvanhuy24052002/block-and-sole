import { useState } from 'react';
import { Link, useSearchParams } from 'react-router';
import { useTranslation } from 'react-i18next';
import { ClipboardCheck, PackageCheck, PackageOpen, Search, ShoppingBag, Store, Truck } from 'lucide-react';
import { Badge } from '@/components/ui/Badge';
import { Button } from '@/components/ui/Button';
import { SelectField, TextField } from '@/components/ui/Field';
import { EmptyState, Skeleton } from '@/components/ui/States';
import { AdminPageHeader, LoadError, Pagination, Panel, StatCard } from '@/features/admin/components';
import { formatDateTime } from '@/features/admin/format';
import { ORDER_STATUSES, PAYMENT_STATUSES, orderTone, paymentTone } from '@/features/admin/orders/options';
import { useOrderQueue, useOrders } from '@/features/admin/orders/queries';
import type { OrderFilters } from '@/features/admin/orders/types';
import { formatMoney } from '@/features/admin/products/options';

const KEYS = ['q', 'status', 'payment', 'delivery', 'from', 'to'] as const;

/** Every order: the work queue at the top (admin reference: tinted tiles), then search and filters. */
export function OrdersPage() {
  const { t } = useTranslation();
  const [params, setParams] = useSearchParams();
  const filters: OrderFilters = {
    q: params.get('q') ?? '',
    status: params.get('status') ?? '',
    payment: params.get('payment') ?? '',
    delivery: params.get('delivery') ?? '',
    from: params.get('from') ?? '',
    to: params.get('to') ?? '',
    page: Math.max(1, Number(params.get('page')) || 1),
  };
  const [draft, setDraft] = useState(filters);
  const orders = useOrders(filters);
  const queue = useOrderQueue();

  const apply = (next: Partial<OrderFilters>) => {
    const merged = { ...filters, ...next, page: next.page ?? 1 };
    const out: Record<string, string> = {};
    for (const key of KEYS) if (merged[key]) out[key] = merged[key];
    if (merged.page > 1) out.page = String(merged.page);
    setParams(out);
  };
  const show = (status: string, delivery = '') => {
    const next = { ...filters, q: '', payment: '', from: '', to: '', status, delivery, page: 1 };
    setDraft(next);
    apply(next);
  };
  const filtered = KEYS.some((key) => filters[key]);

  return (
    <div className="grid gap-6 [&>*]:min-w-0">
      <AdminPageHeader title={t('admin.orders.title')} description={t('admin.orders.intro')} />

      <section aria-labelledby="order-queue" className="grid gap-4">
        <h2 id="order-queue" className="sr-only">{t('admin.orders.queue')}</h2>
        {queue.isPending ? (
          <div className="grid grid-cols-2 gap-4 lg:grid-cols-5" aria-busy="true">
            {[0, 1, 2, 3, 4].map((n) => <Skeleton key={n} className="h-28 w-full" />)}
          </div>
        ) : queue.isError ? (
          <LoadError error={queue.error} onRetry={() => void queue.refetch()} />
        ) : (
          <ul className="grid grid-cols-2 gap-4 lg:grid-cols-5">
            <StatCard tone="amber" icon={<ClipboardCheck className="size-5" aria-hidden="true" />}
              value={queue.data.toPick} label={t('admin.orders.toPick')}
              action={queue.data.toPick > 0 ? { label: t('admin.orders.showThem'), onClick: () => show('CONFIRMED') } : undefined} />
            <StatCard tone="sky" icon={<PackageOpen className="size-5" aria-hidden="true" />}
              value={queue.data.picking} label={t('admin.orders.picking')}
              action={queue.data.picking > 0 ? { label: t('admin.orders.showThem'), onClick: () => show('PROCESSING') } : undefined} />
            <StatCard tone="violet" icon={<PackageCheck className="size-5" aria-hidden="true" />}
              value={queue.data.toShip} label={t('admin.orders.toShip')}
              action={queue.data.toShip > 0 ? { label: t('admin.orders.showThem'), onClick: () => show('PACKED', 'SHIP') } : undefined} />
            <StatCard tone="mint" icon={<Store className="size-5" aria-hidden="true" />}
              value={queue.data.readyForPickup} label={t('admin.orders.awaitingPickup')}
              action={queue.data.readyForPickup > 0 ? { label: t('admin.orders.showThem'), onClick: () => show('READY_FOR_PICKUP') } : undefined} />
            <StatCard tone="brick" icon={<Truck className="size-5" aria-hidden="true" />}
              value={queue.data.shipped} label={t('admin.orders.onTheWay')}
              action={queue.data.shipped > 0 ? { label: t('admin.orders.showThem'), onClick: () => show('SHIPPED') } : undefined} />
          </ul>
        )}
      </section>

      <Panel>
        <form role="search" className="grid gap-3 border-b border-line p-4 sm:grid-cols-2 lg:grid-cols-6 lg:items-end [&>*]:min-w-0"
          onSubmit={(event) => {
            event.preventDefault();
            apply(draft);
          }}>
          <div className="sm:col-span-2 lg:col-span-3">
            <TextField label={t('admin.orders.search')} type="search" value={draft.q}
              onChange={(e) => setDraft({ ...draft, q: e.target.value })} />
          </div>
          <SelectField label={t('admin.status')} value={draft.status}
            onChange={(e) => setDraft({ ...draft, status: e.target.value })}
            options={[{ value: '', label: t('admin.orders.allStatuses') },
              ...ORDER_STATUSES.map((s) => ({ value: s, label: t(`orders.status.${s}`) }))]} />
          <SelectField label={t('admin.orders.payment')} value={draft.payment}
            onChange={(e) => setDraft({ ...draft, payment: e.target.value })}
            options={[{ value: '', label: t('admin.orders.allPayments') },
              ...PAYMENT_STATUSES.map((s) => ({ value: s, label: t(`orders.payment.${s}`) }))]} />
          <SelectField label={t('admin.orders.delivery')} value={draft.delivery}
            onChange={(e) => setDraft({ ...draft, delivery: e.target.value })}
            options={[{ value: '', label: t('admin.orders.allDelivery') },
              { value: 'SHIP', label: t('admin.orders.shipped') }, { value: 'PICKUP', label: t('admin.orders.pickup') }]} />
          <TextField label={t('admin.orders.placedFrom')} type="date" value={draft.from}
            onChange={(e) => setDraft({ ...draft, from: e.target.value })} />
          <TextField label={t('admin.orders.placedTo')} type="date" value={draft.to}
            onChange={(e) => setDraft({ ...draft, to: e.target.value })} />
          <div className="flex flex-wrap gap-3 sm:col-span-2 lg:col-span-4 lg:justify-end">
            <Button type="submit" variant="secondary" icon={<Search className="size-4" aria-hidden="true" />}>{t('admin.search')}</Button>
            {filtered && (
              <Button variant="ghost" onClick={() => {
                const empty = { q: '', status: '', payment: '', delivery: '', from: '', to: '', page: 1 };
                setDraft(empty);
                apply(empty);
              }}>{t('admin.orders.clear')}</Button>
            )}
          </div>
        </form>

        {orders.isPending ? (
          <div aria-busy="true" className="grid gap-2 p-4">
            {[0, 1, 2, 3].map((n) => <Skeleton key={n} className="h-14 w-full" />)}
          </div>
        ) : orders.isError ? (
          <LoadError error={orders.error} onRetry={() => void orders.refetch()} />
        ) : orders.data.items.length === 0 ? (
          <EmptyState icon={<ShoppingBag className="size-8" aria-hidden="true" />}
            title={filtered ? t('admin.orders.noMatch') : t('admin.orders.empty')} />
        ) : (
          <div className="overflow-x-auto">
            <table className="w-full min-w-[64rem] text-left text-sm">
              <caption className="sr-only">{t('admin.orders.title')}</caption>
              <thead className="border-b border-line text-steel">
                <tr>
                  <th scope="col" className="px-4 py-3 font-semibold">{t('admin.orders.order')}</th>
                  <th scope="col" className="px-3 py-3 font-semibold">{t('admin.orders.customer')}</th>
                  <th scope="col" className="px-3 py-3 font-semibold">{t('admin.orders.delivery')}</th>
                  <th scope="col" className="px-3 py-3 font-semibold">{t('admin.status')}</th>
                  <th scope="col" className="px-3 py-3 font-semibold">{t('admin.orders.payment')}</th>
                  <th scope="col" className="px-3 py-3 text-right font-semibold">{t('admin.orders.items')}</th>
                  <th scope="col" className="px-4 py-3 text-right font-semibold">{t('admin.orders.total')}</th>
                </tr>
              </thead>
              <tbody>
                {orders.data.items.map((row) => (
                  <tr key={row.orderNumber} className="border-b border-line last:border-0">
                    <td className="px-4 py-3">
                      <Link to={`/admin/orders/${row.orderNumber}`} className="font-mono font-semibold hover:underline">{row.orderNumber}</Link>
                      <p className="text-steel">{formatDateTime(row.createdAt)}</p>
                    </td>
                    <td className="px-3 py-3">
                      <p className="font-semibold">{row.customerName}{row.guest && <span className="ml-2 font-normal text-steel">({t('admin.orders.guest')})</span>}</p>
                      <p className="text-steel">{row.email}</p>
                    </td>
                    <td className="px-3 py-3">
                      {row.deliveryMethod === 'PICKUP'
                        ? t('admin.orders.pickupAt', { store: row.pickupStore ?? '' })
                        : t(`admin.orders.method.${row.deliveryMethod}`)}
                    </td>
                    <td className="px-3 py-3"><Badge tone={orderTone(row.status)}>{t(`orders.status.${row.status}`)}</Badge></td>
                    <td className="px-3 py-3"><Badge tone={paymentTone(row.paymentStatus)}>{t(`orders.payment.${row.paymentStatus}`)}</Badge></td>
                    <td className="px-3 py-3 text-right tabular-nums">{row.itemCount}</td>
                    <td className="px-4 py-3 text-right tabular-nums">
                      <p className="font-semibold">{formatMoney(row.total)}</p>
                      {row.refundedTotal > 0 && (
                        <p className="text-brick">{t('admin.orders.refundedAmount', { amount: formatMoney(row.refundedTotal) })}</p>
                      )}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </Panel>
      {orders.data && (
        <Pagination page={orders.data.page} pageSize={orders.data.pageSize} total={orders.data.total} onPage={(p) => apply({ page: p })} />
      )}
    </div>
  );
}
