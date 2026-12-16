import { useState } from 'react';
import { Link, useSearchParams } from 'react-router';
import { useTranslation } from 'react-i18next';
import { Search, Store } from 'lucide-react';
import { Badge } from '@/components/ui/Badge';
import { Button } from '@/components/ui/Button';
import { TextField } from '@/components/ui/Field';
import { EmptyState, Skeleton } from '@/components/ui/States';
import { AdminPageHeader, LoadError, Pagination, Panel } from '@/features/admin/components';
import { formatDateTime } from '@/features/admin/format';
import { orderTone } from '@/features/admin/orders/options';
import { useOrders } from '@/features/admin/orders/queries';
import { cn } from '@/lib/cn';

/** The order steps a store works through, the counter first. */
const STEPS = ['READY_FOR_PICKUP', 'PACKED', 'PROCESSING', 'CONFIRMED'] as const;
type Step = (typeof STEPS)[number];

/**
 * Store pickups: who is coming in, what to put on the shelf, what to pick. Store staff see only their own
 * store's orders (the server limits the list); order managers see every store.
 */
export function PickupQueuePage() {
  const { t } = useTranslation();
  const [params, setParams] = useSearchParams();
  const step: Step = (STEPS as readonly string[]).includes(params.get('step') ?? '') ? params.get('step') as Step : 'READY_FOR_PICKUP';
  const q = params.get('q') ?? '';
  const page = Math.max(1, Number(params.get('page')) || 1);
  const [draft, setDraft] = useState(q);
  const orders = useOrders({ delivery: 'PICKUP', status: step, q, page });

  const go = (next: { step?: Step; q?: string; page?: number }) => {
    const out: Record<string, string> = {};
    const s = next.step ?? step;
    if (s !== 'READY_FOR_PICKUP') out.step = s;
    const text = next.q ?? q;
    if (text) out.q = text;
    if (next.page && next.page > 1) out.page = String(next.page);
    setParams(out);
  };

  return (
    <div className="grid gap-6 [&>*]:min-w-0">
      <AdminPageHeader title={t('admin.pickups.title')} description={t('admin.pickups.intro')} />
      <Panel>
        <div className="flex flex-wrap gap-2 border-b border-line p-4" role="group" aria-label={t('admin.pickups.steps')}>
          {STEPS.map((s) => (
            <button key={s} type="button" aria-pressed={s === step} onClick={() => go({ step: s, page: 1 })}
              className={cn('h-11 rounded-control border px-4 text-sm font-semibold',
                s === step ? 'border-ink bg-ink text-paper' : 'border-line bg-paper hover:border-steel')}>
              {t(`admin.pickups.step.${s}`)}
            </button>
          ))}
        </div>
        <form role="search" className="flex flex-wrap items-end gap-3 border-b border-line p-4"
          onSubmit={(event) => {
            event.preventDefault();
            go({ q: draft.trim(), page: 1 });
          }}>
          <div className="min-w-56 flex-1">
            <TextField label={t('admin.pickups.search')} type="search" value={draft} onChange={(e) => setDraft(e.target.value)} />
          </div>
          <Button type="submit" variant="secondary" icon={<Search className="size-4" aria-hidden="true" />}>{t('admin.search')}</Button>
        </form>
        <p className="px-4 pt-4 text-sm text-steel">{t(`admin.pickups.help.${step}`)}</p>
        {orders.isPending ? (
          <div aria-busy="true" className="grid gap-2 p-4">
            {[0, 1, 2].map((n) => <Skeleton key={n} className="h-16 w-full" />)}
          </div>
        ) : orders.isError ? (
          <LoadError error={orders.error} onRetry={() => void orders.refetch()} />
        ) : orders.data.items.length === 0 ? (
          <EmptyState icon={<Store className="size-8" aria-hidden="true" />}
            title={q ? t('admin.pickups.noMatch') : t(`admin.pickups.empty.${step}`)} />
        ) : (
          <ul className="grid gap-3 p-4">
            {orders.data.items.map((row) => (
              <li key={row.orderNumber}>
                <Link to={`/admin/orders/${row.orderNumber}`}
                  className="grid gap-1 rounded-card border border-line p-4 hover:border-steel sm:grid-cols-[1fr_auto] sm:items-center">
                  <span className="min-w-0">
                    <span className="block font-semibold">{row.customerName}</span>
                    <span className="block text-sm text-steel">
                      <span className="font-mono">{row.orderNumber}</span> · {t('admin.pickups.units', { count: row.itemCount })}
                      {row.pickupStore && <> · {row.pickupStore}</>}
                    </span>
                  </span>
                  <span className="flex flex-wrap items-center gap-2 text-sm text-steel sm:justify-end">
                    <Badge tone={orderTone(row.status)}>{t(`orders.status.${row.status}`)}</Badge>
                    {t('admin.pickups.ordered', { when: formatDateTime(row.createdAt) })}
                  </span>
                </Link>
              </li>
            ))}
          </ul>
        )}
      </Panel>
      {orders.data && (
        <Pagination page={orders.data.page} pageSize={orders.data.pageSize} total={orders.data.total} onPage={(p) => go({ page: p })} />
      )}
    </div>
  );
}
