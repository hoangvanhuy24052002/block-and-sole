import { Link, useSearchParams } from 'react-router';
import { useTranslation } from 'react-i18next';
import { CircleCheck } from 'lucide-react';
import { Badge } from '@/components/ui/Badge';
import { EmptyState, Skeleton } from '@/components/ui/States';
import { AdminPageHeader, LoadError, Pagination, Panel } from '@/features/admin/components';
import { StatusBadge } from '@/features/admin/products/StatusBadge';
import { useImageIssues } from '@/features/admin/productQueries';

/** Colours that cannot be sold yet or have photos without alt text. */
export function ImageIssuesPage() {
  const { t } = useTranslation();
  const [params, setParams] = useSearchParams();
  const page = Math.max(1, Number(params.get('page')) || 1);
  const issues = useImageIssues(page);

  return (
    <div className="grid gap-6 [&>*]:min-w-0">
      <AdminPageHeader title={t('admin.issues.title')} description={t('admin.issues.intro')} />
      <Panel>
        {issues.isPending ? (
          <div aria-busy="true" className="grid gap-2 p-4">
            {[0, 1, 2].map((n) => <Skeleton key={n} className="h-12 w-full" />)}
          </div>
        ) : issues.isError ? (
          <LoadError error={issues.error} onRetry={() => void issues.refetch()} />
        ) : issues.data.items.length === 0 ? (
          <EmptyState icon={<CircleCheck className="size-8" aria-hidden="true" />} title={t('admin.issues.none')} />
        ) : (
          <div className="overflow-x-auto">
            <table className="w-full min-w-[44rem] text-left">
              <caption className="sr-only">{t('admin.issues.title')}</caption>
              <thead className="border-b border-line text-sm text-steel">
                <tr>
                  <th scope="col" className="px-4 py-3 font-semibold">{t('admin.products.product')}</th>
                  <th scope="col" className="px-4 py-3 font-semibold">{t('admin.issues.colour')}</th>
                  <th scope="col" className="px-4 py-3 font-semibold">{t('admin.issues.problems')}</th>
                  <th scope="col" className="px-4 py-3 text-right font-semibold">{t('admin.actions')}</th>
                </tr>
              </thead>
              <tbody>
                {issues.data.items.map((issue) => (
                  <tr key={issue.colourwayId} className="border-b border-line last:border-0">
                    <td className="px-4 py-3">
                      <p className="font-semibold">{issue.productName}</p>
                      <StatusBadge status={issue.productStatus} />
                    </td>
                    <td className="px-4 py-3 text-sm">{issue.colourName} <span className="text-steel">· {issue.styleCode}</span></td>
                    <td className="px-4 py-3">
                      <div className="flex flex-wrap gap-1.5">
                        {issue.noPrimary && <Badge tone="sale">{t('admin.issues.noPrimary')}</Badge>}
                        {issue.primaryWithoutAlt && <Badge tone="sale">{t('admin.issues.primaryNoAlt')}</Badge>}
                        {issue.missingAlt > 0 && <Badge tone="neutral">{t('admin.issues.missingAlt', { count: issue.missingAlt })}</Badge>}
                        {issue.failed > 0 && <Badge tone="neutral">{t('admin.issues.failed', { count: issue.failed })}</Badge>}
                      </div>
                    </td>
                    <td className="px-4 py-3 text-right">
                      <Link to={`/admin/products/${issue.productId}?step=images`} className="text-sm font-semibold underline">
                        {t('admin.issues.fix')}<span className="sr-only"> {issue.productName}, {issue.colourName}</span>
                      </Link>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </Panel>
      {issues.data && (
        <Pagination page={issues.data.page} pageSize={issues.data.pageSize} total={issues.data.total}
          onPage={(next) => setParams(next > 1 ? { page: String(next) } : {})} />
      )}
    </div>
  );
}
