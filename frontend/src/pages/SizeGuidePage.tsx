import { useTranslation } from 'react-i18next';
import { ErrorState, Skeleton } from '@/components/ui/States';
import { usePageTitle } from '@/lib/usePageTitle';
import { useSizeChart } from '@/features/catalog/queries';
import { SizeTables } from '@/features/catalog/components/SizeTables';

export function SizeGuidePage() {
  const { t } = useTranslation();
  usePageTitle(t('sizeGuide.title'));
  const chart = useSizeChart(true);
  return (
    <div className="mx-auto max-w-4xl px-4 py-10 sm:px-8 md:py-14">
      <h1 className="font-wide mb-3 text-4xl md:text-5xl">{t('sizeGuide.title')}</h1>
      <p className="mb-6 text-steel">{t('sizeGuide.intro')}</p>
      <section aria-labelledby="measure" className="mb-10 rounded-card bg-offwhite p-6">
        <h2 id="measure" className="mb-2 text-xl">{t('sizeGuide.measureTitle')}</h2>
        <ol className="list-decimal space-y-1 pl-5 text-sm">
          <li>{t('sizeGuide.measure1')}</li>
          <li>{t('sizeGuide.measure2')}</li>
          <li>{t('sizeGuide.measure3')}</li>
        </ol>
      </section>
      {chart.isPending && <Skeleton className="h-96 w-full" />}
      {chart.error && <ErrorState title={t('errors.loadFailed')} onRetry={() => void chart.refetch()} />}
      {chart.data && <SizeTables rows={chart.data.rows} />}
    </div>
  );
}
