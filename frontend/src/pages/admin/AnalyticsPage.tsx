import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { BarChart3, Download } from 'lucide-react';
import { Button } from '@/components/ui/Button';
import { SelectField } from '@/components/ui/Field';
import { EmptyState, Skeleton } from '@/components/ui/States';
import { toast } from '@/components/ui/toast-store';
import { cn } from '@/lib/cn';
import { AdminPageHeader, LoadError, Panel } from '@/features/admin/components';
import { saveErrorMessage } from '@/features/admin/format';
import { downloadReport, useReport, useReports } from '@/features/admin/analytics/queries';
import { RangePicker } from '@/features/admin/analytics/RangePicker';
import { formatBucket, formatCell } from '@/features/admin/analytics/format';
import { useRangeParams } from '@/features/admin/analytics/useRangeParams';
import type { Report } from '@/features/admin/analytics/types';

const GROUPS = ['day', 'week', 'month', 'year'] as const;
const NUMERIC = new Set(['COUNT', 'MONEY', 'PERCENT', 'DECIMAL']);

/** /admin/analytics: the reports, each a table for the chosen dates, with the same table as a CSV file. */
export function AnalyticsPage() {
  const { t } = useTranslation();
  const { range, setRange, params, setParams } = useRangeParams();
  const reports = useReports();
  const key = params.get('report') ?? 'sales';
  const info = reports.data?.find((r) => r.key === key);
  const groupParam = params.get('groupBy') ?? '';
  const groupBy = info?.grouped ? (GROUPS as readonly string[]).includes(groupParam) ? groupParam : 'day' : undefined;
  const report = useReport(key, range, groupBy);
  const [downloading, setDownloading] = useState(false);

  const setParam = (name: string, value: string | undefined) => {
    const out = new URLSearchParams(params);
    if (value) out.set(name, value);
    else out.delete(name);
    if (name === 'report') out.delete('groupBy');
    setParams(out);
  };
  const download = async (r: Report) => {
    setDownloading(true);
    try {
      await downloadReport(r.key, r.range, r.groupBy ?? undefined);
    } catch (e) {
      toast.error(saveErrorMessage(t, e));
    } finally {
      setDownloading(false);
    }
  };

  return (
    <div className="grid gap-6 [&>*]:min-w-0">
      <AdminPageHeader title={t('admin.analytics.title')} description={t('admin.analytics.intro')}
        actions={report.data && (
          <Button variant="secondary" loading={downloading} icon={<Download className="size-4" aria-hidden="true" />}
            onClick={() => void download(report.data)}>
            {t('admin.analytics.download')}
          </Button>
        )} />
      <Panel className="flex flex-wrap items-end gap-3 p-4">
        <div className="w-60">
          <SelectField label={t('admin.analytics.report')} value={key} onChange={(e) => setParam('report', e.target.value)}
            options={(reports.data ?? [{ key, title: info?.title ?? key, grouped: false }]).map((r) => ({ value: r.key, label: r.title }))} />
        </div>
        {info?.grouped && (
          <div className="w-40">
            <SelectField label={t('admin.analytics.groupBy')} value={groupBy} onChange={(e) => setParam('groupBy', e.target.value)}
              options={GROUPS.map((g) => ({ value: g, label: t(`admin.analytics.group.${g}`) }))} />
          </div>
        )}
        <RangePicker key={report.data ? `${report.data.range.from}:${report.data.range.to}` : 'loading'}
          current={report.data?.range} onChange={setRange} />
      </Panel>
      {report.isPending ? (
        <Skeleton className="h-96 w-full" />
      ) : report.isError ? (
        <LoadError error={report.error} onRetry={() => void report.refetch()} />
      ) : (
        <ReportTable report={report.data} stale={report.isPlaceholderData} />
      )}
    </div>
  );
}

function ReportTable({ report, stale }: { report: Report; stale: boolean }) {
  const { t } = useTranslation();
  const totals = report.totals;
  return (
    <Panel className={cn(stale && 'opacity-60')}>
      <div className="flex flex-wrap items-baseline justify-between gap-2 px-4 pt-4">
        <h2 className="font-display text-lg font-bold">{report.title}</h2>
        <p className="text-sm text-steel">{t('admin.analytics.rangeShown', {
          from: formatBucket(report.range.from, 'DAY', true), to: formatBucket(report.range.to, 'DAY', true), zone: report.range.timeZone })}</p>
      </div>
      {report.rows.length === 0 ? (
        <EmptyState icon={<BarChart3 className="size-8" aria-hidden="true" />} title={t('admin.analytics.empty')} />
      ) : (
        <div className="mt-3 max-h-[36rem] overflow-auto" tabIndex={0} role="region" aria-label={report.title}>
          <table className="w-full min-w-[40rem] text-left text-sm">
            <caption className="sr-only">{report.title}</caption>
            <thead className="sticky top-0 border-b border-line bg-paper text-steel">
              <tr>
                {report.columns.map((c) => (
                  <th key={c.key} scope="col" className={cn('px-4 py-3 font-semibold', NUMERIC.has(c.kind) && 'text-right')}>{c.label}</th>
                ))}
              </tr>
            </thead>
            <tbody>
              {report.rows.map((row, i) => (
                <tr key={i} className="border-b border-line last:border-0">
                  {report.columns.map((c, j) => (
                    <td key={c.key} className={cn('px-4 py-2', NUMERIC.has(c.kind) && 'text-right tabular-nums', j === 0 && 'font-semibold')}>
                      {formatCell(row[c.key], c)}
                    </td>
                  ))}
                </tr>
              ))}
            </tbody>
            {totals && Object.keys(totals).length > 0 && (
              <tfoot className="sticky bottom-0 border-t-2 border-ink bg-paper font-semibold">
                <tr>
                  {report.columns.map((c, j) => (
                    <td key={c.key} className={cn('px-4 py-3', NUMERIC.has(c.kind) && 'text-right tabular-nums')}>
                      {j === 0 ? t('admin.analytics.total') : c.key in totals ? formatCell(totals[c.key], c) : ''}
                    </td>
                  ))}
                </tr>
              </tfoot>
            )}
          </table>
        </div>
      )}
      {report.notes.length > 0 && (
        <ul className="grid gap-1 border-t border-line p-4 text-xs text-steel">
          {report.notes.map((note) => <li key={note}>{note}</li>)}
        </ul>
      )}
    </Panel>
  );
}
