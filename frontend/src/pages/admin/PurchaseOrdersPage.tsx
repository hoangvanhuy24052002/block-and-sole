import { Link, useSearchParams } from 'react-router';
import { useTranslation } from 'react-i18next';
import { ClipboardList, Plus } from 'lucide-react';
import { Badge } from '@/components/ui/Badge';
import { buttonClasses } from '@/components/ui/buttonStyles';
import { SelectField } from '@/components/ui/Field';
import { EmptyState, Skeleton } from '@/components/ui/States';
import { AdminPageHeader, LoadError, Pagination, Panel } from '@/features/admin/components';
import { formatDateTime } from '@/features/admin/format';
import { PO_STATUSES, statusTone } from '@/features/admin/inventory/options';
import { usePurchaseOrders, useSuppliers } from '@/features/admin/inventory/queries';
import { formatMoney } from '@/features/admin/products/options';

export function PurchaseOrdersPage() {
  const { t } = useTranslation();
  const [params, setParams] = useSearchParams();
  const status = params.get('status') ?? '';
  const page = Math.max(1, Number(params.get('page')) || 1);
  const orders = usePurchaseOrders(status, page);
  const suppliers = useSuppliers();
  const hasSuppliers = (suppliers.data ?? []).some((s) => s.active);
  const costColumn = (orders.data?.items ?? []).some((o) => o.totalCost !== undefined);
  const set = (next: { status?: string; page?: number }) => {
    const out: Record<string, string> = {};
    const s = next.status ?? status;
    if (s) out.status = s;
    if (next.page && next.page > 1) out.page = String(next.page);
    setParams(out);
  };

  return (
    <div className="grid gap-6 [&>*]:min-w-0">
      <AdminPageHeader
        title={t('admin.purchaseOrders.title')}
        description={t('admin.purchaseOrders.intro')}
        actions={hasSuppliers ? (
          <Link to="/admin/purchase-orders/new" className={buttonClasses('primary', 'md')}>
            <Plus className="size-4" aria-hidden="true" />
            {t('admin.purchaseOrders.add')}
          </Link>
        ) : suppliers.data && (
          <Link to="/admin/suppliers" className={buttonClasses('secondary', 'md')}>{t('admin.purchaseOrders.addSupplierFirst')}</Link>
        )}
      />
      <Panel>
        <div className="flex flex-wrap items-end gap-3 border-b border-line p-4">
          <div className="w-56">
            <SelectField label={t('admin.status')} value={status} onChange={(e) => set({ status: e.target.value })}
              options={[{ value: '', label: t('admin.purchaseOrders.allStatuses') },
                ...PO_STATUSES.map((s) => ({ value: s, label: t(`admin.poStatus.${s}`) }))]} />
          </div>
        </div>
        {orders.isPending ? (
          <div aria-busy="true" className="grid gap-2 p-4">
            {[0, 1, 2].map((n) => <Skeleton key={n} className="h-12 w-full" />)}
          </div>
        ) : orders.isError ? (
          <LoadError error={orders.error} onRetry={() => void orders.refetch()} />
        ) : orders.data.items.length === 0 ? (
          <EmptyState icon={<ClipboardList className="size-8" aria-hidden="true" />}
            title={status ? t('admin.purchaseOrders.noMatch') : t('admin.purchaseOrders.empty')} />
        ) : (
          <div className="overflow-x-auto">
            <table className="w-full min-w-[52rem] text-left text-sm">
              <caption className="sr-only">{t('admin.purchaseOrders.title')}</caption>
              <thead className="border-b border-line text-steel">
                <tr>
                  <th scope="col" className="px-4 py-3 font-semibold">{t('admin.purchaseOrders.number')}</th>
                  <th scope="col" className="px-4 py-3 font-semibold">{t('admin.purchaseOrders.supplier')}</th>
                  <th scope="col" className="px-4 py-3 font-semibold">{t('admin.purchaseOrders.deliverTo')}</th>
                  <th scope="col" className="px-4 py-3 font-semibold">{t('admin.status')}</th>
                  <th scope="col" className="px-4 py-3 text-right font-semibold">{t('admin.purchaseOrders.received')}</th>
                  {costColumn && <th scope="col" className="px-4 py-3 text-right font-semibold">{t('admin.purchaseOrders.total')}</th>}
                  <th scope="col" className="px-4 py-3 font-semibold">{t('admin.purchaseOrders.expected')}</th>
                </tr>
              </thead>
              <tbody>
                {orders.data.items.map((row) => (
                  <tr key={row.id} className="border-b border-line last:border-0">
                    <td className="px-4 py-3">
                      <Link to={`/admin/purchase-orders/${row.id}`} className="font-mono font-semibold hover:underline">{row.number}</Link>
                      <span className="block text-steel">{formatDateTime(row.createdAt)}</span>
                    </td>
                    <td className="px-4 py-3">{row.supplierName}</td>
                    <td className="px-4 py-3">{row.locationName}</td>
                    <td className="px-4 py-3"><Badge tone={statusTone(row.status)}>{t(`admin.poStatus.${row.status}`)}</Badge></td>
                    <td className="px-4 py-3 text-right tabular-nums">
                      {t('admin.purchaseOrders.receivedOf', { received: row.unitsReceived, ordered: row.unitsOrdered })}
                    </td>
                    {costColumn && <td className="px-4 py-3 text-right tabular-nums">{row.totalCost === undefined ? '—' : formatMoney(row.totalCost)}</td>}
                    <td className="px-4 py-3">{row.expectedOn ?? '—'}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </Panel>
      {orders.data && (
        <Pagination page={orders.data.page} pageSize={orders.data.pageSize} total={orders.data.total} onPage={(p) => set({ page: p })} />
      )}
    </div>
  );
}
