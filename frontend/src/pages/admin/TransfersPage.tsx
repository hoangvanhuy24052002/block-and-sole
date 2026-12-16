import { Link, useSearchParams } from 'react-router';
import { useTranslation } from 'react-i18next';
import { ArrowRight, Plus, Truck } from 'lucide-react';
import { Badge } from '@/components/ui/Badge';
import { buttonClasses } from '@/components/ui/buttonStyles';
import { SelectField } from '@/components/ui/Field';
import { EmptyState, Skeleton } from '@/components/ui/States';
import { AdminPageHeader, LoadError, Pagination, Panel } from '@/features/admin/components';
import { formatDateTime } from '@/features/admin/format';
import { statusTone, TRANSFER_STATUSES } from '@/features/admin/inventory/options';
import { useTransfers } from '@/features/admin/inventory/queries';

export function TransfersPage() {
  const { t } = useTranslation();
  const [params, setParams] = useSearchParams();
  const status = params.get('status') ?? '';
  const page = Math.max(1, Number(params.get('page')) || 1);
  const transfers = useTransfers(status, page);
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
        title={t('admin.transfers.title')}
        description={t('admin.transfers.intro')}
        actions={
          <Link to="/admin/transfers/new" className={buttonClasses('primary', 'md')}>
            <Plus className="size-4" aria-hidden="true" />
            {t('admin.transfers.add')}
          </Link>
        }
      />
      <Panel>
        <div className="flex flex-wrap items-end gap-3 border-b border-line p-4">
          <div className="w-52">
            <SelectField label={t('admin.status')} value={status} onChange={(e) => set({ status: e.target.value })}
              options={[{ value: '', label: t('admin.transfers.allStatuses') },
                ...TRANSFER_STATUSES.map((s) => ({ value: s, label: t(`admin.transferStatus.${s}`) }))]} />
          </div>
        </div>
        {transfers.isPending ? (
          <div aria-busy="true" className="grid gap-2 p-4">
            {[0, 1, 2].map((n) => <Skeleton key={n} className="h-12 w-full" />)}
          </div>
        ) : transfers.isError ? (
          <LoadError error={transfers.error} onRetry={() => void transfers.refetch()} />
        ) : transfers.data.items.length === 0 ? (
          <EmptyState icon={<Truck className="size-8" aria-hidden="true" />}
            title={status ? t('admin.transfers.noMatch') : t('admin.transfers.empty')} />
        ) : (
          <div className="overflow-x-auto">
            <table className="w-full min-w-[48rem] text-left">
              <caption className="sr-only">{t('admin.transfers.title')}</caption>
              <thead className="border-b border-line text-sm text-steel">
                <tr>
                  <th scope="col" className="px-4 py-3 font-semibold">{t('admin.transfers.number')}</th>
                  <th scope="col" className="px-4 py-3 font-semibold">{t('admin.transfers.route')}</th>
                  <th scope="col" className="px-4 py-3 font-semibold">{t('admin.status')}</th>
                  <th scope="col" className="px-4 py-3 text-right font-semibold">{t('admin.transfers.units')}</th>
                  <th scope="col" className="px-4 py-3 font-semibold">{t('admin.transfers.created')}</th>
                </tr>
              </thead>
              <tbody>
                {transfers.data.items.map((row) => (
                  <tr key={row.id} className="border-b border-line text-sm last:border-0">
                    <td className="px-4 py-3">
                      <Link to={`/admin/transfers/${row.id}`} className="font-mono font-semibold hover:underline">{row.number}</Link>
                    </td>
                    <td className="px-4 py-3">
                      <span className="inline-flex flex-wrap items-center gap-1">
                        {row.fromName}
                        <ArrowRight className="size-4 text-steel" aria-label={t('admin.transfers.to')} />
                        {row.toName}
                      </span>
                    </td>
                    <td className="px-4 py-3"><Badge tone={statusTone(row.status)}>{t(`admin.transferStatus.${row.status}`)}</Badge></td>
                    <td className="px-4 py-3 text-right tabular-nums">{t('admin.transfers.linesUnits', { lines: row.lines, units: row.units })}</td>
                    <td className="px-4 py-3 text-steel">{formatDateTime(row.createdAt)}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </Panel>
      {transfers.data && (
        <Pagination page={transfers.data.page} pageSize={transfers.data.pageSize} total={transfers.data.total}
          onPage={(p) => set({ page: p })} />
      )}
    </div>
  );
}
