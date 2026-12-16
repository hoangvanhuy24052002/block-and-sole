import { Link } from 'react-router';
import { useTranslation } from 'react-i18next';
import { EmptyState, ErrorState, Skeleton } from '@/components/ui/States';
import { usePageTitle } from '@/lib/usePageTitle';
import { useBrands } from '@/features/catalog/queries';

/** Brands A–Z, grouped by first letter, with a jump list. Only brands with products are shown. */
export function BrandsPage() {
  const { t } = useTranslation();
  usePageTitle(t('brandsPage.title'));
  const brands = useBrands();

  const groups = new Map<string, NonNullable<typeof brands.data>['brands']>();
  for (const b of brands.data?.brands ?? []) {
    const first = b.name.charAt(0).toUpperCase();
    const letter = /^[A-Z]$/.test(first) ? first : '#';
    groups.set(letter, [...(groups.get(letter) ?? []), b]);
  }

  return (
    <div className="mx-auto max-w-[90rem] px-4 py-10 sm:px-8 md:py-14">
      <h1 className="font-wide mb-8 text-4xl md:text-5xl">{t('brandsPage.title')}</h1>
      {brands.isPending && <Skeleton className="h-64 w-full" />}
      {brands.error && <ErrorState title={t('errors.loadFailed')} onRetry={() => void brands.refetch()} />}
      {brands.data && groups.size === 0 && <EmptyState title={t('brandsPage.empty')} />}
      {groups.size > 0 && (
        <>
          <nav aria-label={t('brandsPage.jump')} className="mb-10">
            <ul className="flex flex-wrap gap-1">
              {[...groups.keys()].map((l) => (
                <li key={l}>
                  <a href={`#letter-${l}`} className="grid size-10 place-items-center rounded-control bg-offwhite font-semibold hover:bg-curb">{l}</a>
                </li>
              ))}
            </ul>
          </nav>
          <div className="grid gap-10 sm:grid-cols-2 lg:grid-cols-4">
            {[...groups.entries()].map(([letter, list]) => (
              <section key={letter} id={`letter-${letter}`} aria-labelledby={`h-${letter}`} className="scroll-mt-40">
                <h2 id={`h-${letter}`} className="font-wide mb-3 border-b border-ink pb-2 text-2xl">{letter}</h2>
                <ul className="flex flex-col gap-1">
                  {list.map((b) => (
                    <li key={b.slug}>
                      <Link to={`/brands/${b.slug}`} className="flex items-center justify-between gap-2 rounded-control py-1 hover:underline">
                        <span className="flex items-center gap-2">
                          {b.logoUrl && (
                            // Decorative: the brand name follows as text.
                            <img src={b.logoUrl} alt="" width={32} height={32} loading="lazy" className="size-8 object-contain" />
                          )}
                          {b.name}
                        </span>
                        <span className="text-sm text-steel">{b.productCount}</span>
                      </Link>
                    </li>
                  ))}
                </ul>
              </section>
            ))}
          </div>
        </>
      )}
    </div>
  );
}
