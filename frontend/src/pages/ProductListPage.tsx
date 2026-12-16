import { useMemo, useState } from 'react';
import { Link, useParams, useSearchParams } from 'react-router';
import { useTranslation } from 'react-i18next';
import type { TFunction } from 'i18next';
import { Grid2x2, Grid3x3, SlidersHorizontal, X } from 'lucide-react';
import { Button } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { DropdownMenu } from '@/components/ui/DropdownMenu';
import { EmptyState, ErrorState, Skeleton } from '@/components/ui/States';
import { ApiError } from '@/lib/api';
import { cn } from '@/lib/cn';
import { usePageTitle } from '@/lib/usePageTitle';
import { useProductPages } from '@/features/catalog/queries';
import type { Crumb, Facets, ProductPage } from '@/features/catalog/types';
import { ProductCard } from '@/features/catalog/components/ProductCard';
import { FilterPanel } from '@/features/catalog/components/FilterPanel';
import { MULTI_KEYS, readMulti, type MultiKey } from '@/features/catalog/filterParams';
import { NotFoundPage } from './ErrorPages';

/** What a route fixes before any filter: a category path, a brand, a collection, or a search. */
export interface ListScope {
  kind: 'category' | 'brand' | 'collection' | 'search';
  category?: string;
  brand?: string;
  collection?: 'new' | 'sale' | 'under-100' | 'coming-soon';
}

const SORTS = ['recommended', 'newest', 'best-sellers', 'top-rated', 'price-asc', 'price-desc', 'discount'] as const;

/** `/men`, `/men/running`, `/sneakers/retro` and so on. */
export function CategoryListPage() {
  const { department = '', sub } = useParams();
  const path = sub ? `${department}/${sub}` : department;
  return <ProductListPage key={path} scope={{ kind: 'category', category: path }} />;
}

export function BrandListPage() {
  const { slug = '' } = useParams();
  if (!/^[a-z0-9]+(-[a-z0-9]+)*$/.test(slug)) return <NotFoundPage />;
  return <ProductListPage key={slug} scope={{ kind: 'brand', brand: slug }} />;
}

export function ProductListPage({ scope }: { scope: ListScope }) {
  const { t } = useTranslation();
  const [params, setParams] = useSearchParams();
  const [filtersOpen, setFiltersOpen] = useState(false);
  const pages = Math.min(20, Math.max(1, Number.parseInt(params.get('page') ?? '1', 10) || 1));
  const view = params.get('view') === 'large' ? 'large' : 'grid';
  const query = scope.kind === 'search' ? (params.get('q') ?? '').trim() : '';

  const apiParams = useMemo(() => {
    const p = new URLSearchParams();
    for (const [k, v] of params) if (k !== 'view' && k !== 'page') p.set(k, v);
    if (scope.category) p.set('category', scope.category);
    if (scope.brand) p.set('brand', scope.brand);
    if (scope.collection) p.set('collection', scope.collection);
    return p;
  }, [params, scope]);

  const results = useProductPages(scope.kind === 'search' ? '/search' : '/products', apiParams, scope.kind === 'search' && !query ? 0 : pages);
  const first = results[0];
  const firstData: ProductPage | undefined = first?.data;
  usePageTitle(firstData?.heading.title ?? (query ? t('search.resultsFor', { query }) : t('catalog.loading')));

  const update = (mutate: (p: URLSearchParams) => void) => {
    const next = new URLSearchParams(params);
    mutate(next);
    next.delete('page');
    setParams(next, { preventScrollReset: true });
  };
  const toggle = (key: MultiKey, value: string) =>
    update((p) => {
      const current = readMulti(p, key);
      const next = current.includes(value) ? current.filter((v) => v !== value) : [...current, value];
      if (next.length) p.set(key, next.join(','));
      else p.delete(key);
    });
  const set = (key: string, value: string | null) =>
    update((p) => {
      if (value === null) p.delete(key);
      else p.set(key, value);
    });

  if (scope.kind === 'search' && !query) {
    return (
      <div className="mx-auto max-w-[90rem] px-4 py-16 sm:px-8">
        <EmptyState title={t('search.emptyTitle')} body={t('search.emptyBody')} />
      </div>
    );
  }

  if (first?.error instanceof ApiError && first.error.status === 404) return <NotFoundPage />;
  if (first?.error) {
    return (
      <div className="mx-auto max-w-[90rem] px-4 py-16 sm:px-8">
        <ErrorState
          title={first.error instanceof ApiError && first.error.status === 400 ? t('catalog.badFilters') : t('errors.loadFailed')}
          body={first.error.message}
          requestId={first.error instanceof ApiError ? first.error.requestId : undefined}
          onRetry={() => void first.refetch()}
        />
      </div>
    );
  }

  const items = results.flatMap((r) => r.data?.items ?? []);
  const total = firstData?.total ?? 0;
  const loadingMore = results.slice(1).some((r) => r.isPending);
  const locked = [scope.brand ? 'brand' : '', scope.collection === 'sale' ? 'sale' : '', scope.collection === 'under-100' ? 'price' : ''];
  const chips = activeChips(params, firstData?.facets, t);
  const categoryHref = (path: string) =>
    scope.kind === 'search' ? `/search?${withParam(params, 'category', path)}` : `/${path}?${withoutPage(params)}`;

  return (
    <div className="mx-auto max-w-[90rem] px-4 pb-20 sm:px-8">
      <Breadcrumbs crumbs={firstData?.heading.breadcrumbs} />

      <header className="mb-6 bg-offwhite px-6 py-10 md:px-12 md:py-14">
        {firstData ? (
          <div className="flex max-w-2xl flex-col gap-3">
            <h1 className="font-wide text-3xl md:text-5xl">{firstData.heading.title}</h1>
            {firstData.heading.description && <p className="text-steel">{firstData.heading.description}</p>}
            <p className="text-sm font-semibold" aria-live="polite">{t('catalog.productCount', { count: total })}</p>
          </div>
        ) : (
          <div className="flex flex-col gap-3">
            <Skeleton className="h-10 w-72" />
            <Skeleton className="h-4 w-96 max-w-full" />
          </div>
        )}
      </header>

      {firstData?.search?.didYouMean && (
        <p className="mb-4 text-sm">
          {t('search.didYouMean')}{' '}
          <Link className="font-semibold underline underline-offset-4" to={`/search?q=${encodeURIComponent(firstData.search.didYouMean)}`}>
            {firstData.search.didYouMean}
          </Link>
        </p>
      )}

      <div className="sticky top-14 z-20 -mx-4 mb-4 grid grid-cols-[1fr_auto_1fr] items-center gap-2 bg-paper/95 px-4 py-3 backdrop-blur sm:-mx-8 sm:px-8 lg:top-[6.5rem]">
        <div>
          <Button variant="secondary" size="sm" onClick={() => setFiltersOpen(true)} aria-haspopup="dialog">
            <SlidersHorizontal aria-hidden="true" className="size-4" />
            {t('filters.title')}
            {chips.length > 0 && <span className="ml-1 rounded-full bg-ink px-1.5 text-xs text-paper">{chips.length}</span>}
          </Button>
        </div>
        <div className="flex items-center gap-1" role="group" aria-label={t('catalog.gridView')}>
          <button
            type="button"
            aria-pressed={view === 'grid'}
            aria-label={t('catalog.viewGrid')}
            onClick={() => set('view', null)}
            className={cn('rounded-control p-2', view === 'grid' ? 'text-ink' : 'text-mist')}
          >
            <Grid3x3 aria-hidden="true" className="size-4" />
          </button>
          <button
            type="button"
            aria-pressed={view === 'large'}
            aria-label={t('catalog.viewLarge')}
            onClick={() => set('view', 'large')}
            className={cn('rounded-control p-2', view === 'large' ? 'text-ink' : 'text-mist')}
          >
            <Grid2x2 aria-hidden="true" className="size-4" />
          </button>
        </div>
        <div className="flex justify-end">
          <DropdownMenu
            label={t('catalog.sortButton')}
            align="end"
            items={(query ? (['relevance', ...SORTS] as const) : SORTS).map((s) => ({
              id: s,
              label: t(`catalog.sort.${s}`),
              checked: currentSort(params, query) === s,
              onSelect: () => set('sort', s === (query ? 'relevance' : 'recommended') ? null : s),
            }))}
          />
        </div>
      </div>

      {chips.length > 0 && (
        <ul className="mb-6 flex flex-wrap items-center gap-2" aria-label={t('filters.active')}>
          {chips.map((c) => (
            <li key={`${c.key}:${c.value}`}>
              <button
                type="button"
                onClick={() => (MULTI_KEYS.includes(c.key as MultiKey) ? toggle(c.key as MultiKey, c.value) : set(c.key, null))}
                className="inline-flex h-8 items-center gap-1.5 rounded-full bg-offwhite px-3 text-sm hover:bg-line"
                aria-label={t('filters.remove', { label: c.label })}
              >
                {c.label}
                <X aria-hidden="true" className="size-3.5" />
              </button>
            </li>
          ))}
          <li>
            <button
              type="button"
              onClick={() => update((p) => {
                [...MULTI_KEYS, 'price', 'sale', 'available', 'category'].forEach((k) => p.delete(k));
              })}
              className="h-8 px-2 text-sm font-semibold underline underline-offset-4"
            >
              {t('filters.clearAll')}
            </button>
          </li>
        </ul>
      )}

      {!firstData ? (
        <Grid view={view}>
          {Array.from({ length: 8 }, (_, i) => (
            <li key={i} className="flex flex-col gap-3">
              <Skeleton className="aspect-square w-full" />
              <Skeleton className="h-4 w-3/4" />
              <Skeleton className="h-4 w-1/3" />
            </li>
          ))}
        </Grid>
      ) : items.length === 0 ? (
        <EmptyState
          title={query ? t('search.noResultsTitle', { query }) : t('catalog.emptyTitle')}
          body={chips.length > 0 ? t('catalog.emptyFilteredBody') : t('catalog.emptyBody')}
          action={
            <div className="flex flex-col items-center gap-4">
              {chips.length > 0 && (
                <Button variant="secondary" onClick={() => update((p) => [...MULTI_KEYS, 'price', 'sale', 'available'].forEach((k) => p.delete(k)))}>
                  {t('filters.clearAll')}
                </Button>
              )}
              {(firstData.search?.popular.length ?? 0) > 0 && (
                <div className="flex flex-wrap justify-center gap-2">
                  <span className="text-sm text-steel">{t('search.tryPopular')}</span>
                  {firstData.search?.popular.map((q) => (
                    <Link key={q} to={`/search?q=${encodeURIComponent(q)}`} className="text-sm font-semibold underline underline-offset-4">
                      {q}
                    </Link>
                  ))}
                </div>
              )}
              <Link to="/new-arrivals" className="text-sm font-semibold underline underline-offset-4">{t('catalog.browseNew')}</Link>
            </div>
          }
        />
      ) : (
        <>
          <Grid view={view}>
            {items.map((p, i) => (
              <li key={`${p.slug}-${i}`}>
                <ProductCard
                  product={p}
                  priority={i < 4}
                  highlight={query || undefined}
                  sizes={view === 'large' ? '(min-width: 768px) 48vw, 96vw' : undefined}
                />
              </li>
            ))}
          </Grid>
          <div className="mt-12 flex flex-col items-center gap-3">
            <p className="text-sm text-steel">{t('catalog.showing', { shown: items.length, total })}</p>
            {items.length < total && (
              <Button
                variant="secondary"
                loading={loadingMore}
                onClick={() => {
                  const next = new URLSearchParams(params);
                  next.set('page', String(pages + 1));
                  setParams(next, { preventScrollReset: true });
                }}
              >
                {t('catalog.loadMore')}
              </Button>
            )}
          </div>
        </>
      )}

      <Dialog
        open={filtersOpen}
        onClose={() => setFiltersOpen(false)}
        title={t('filters.title')}
        variant="drawer"
        footer={
          <div className="flex w-full items-center gap-3">
            {chips.length > 0 && (
              <Button variant="ghost" onClick={() => update((p) => [...MULTI_KEYS, 'price', 'sale', 'available'].forEach((k) => p.delete(k)))}>
                {t('filters.clearAll')}
              </Button>
            )}
            <Button className="flex-1" onClick={() => setFiltersOpen(false)}>
              {t('filters.show', { count: total })}
            </Button>
          </div>
        }
      >
        {firstData && (
          <FilterPanel
            facets={firstData.facets}
            params={params}
            locked={locked}
            categoryHref={categoryHref}
            onToggle={toggle}
            onSet={set}
          />
        )}
      </Dialog>
    </div>
  );
}

function Grid({ view, children }: { view: 'grid' | 'large'; children: React.ReactNode }) {
  return (
    <ul className={cn('grid gap-x-4 gap-y-10', view === 'large' ? 'grid-cols-1 sm:grid-cols-2' : 'grid-cols-2 md:grid-cols-3 lg:grid-cols-4')}>
      {children}
    </ul>
  );
}

export function Breadcrumbs({ crumbs }: { crumbs: Crumb[] | undefined }) {
  const { t } = useTranslation();
  if (!crumbs || crumbs.length < 2) return <div className="h-12" />;
  return (
    <nav aria-label={t('a11y.breadcrumbs')} className="py-4">
      <ol className="flex flex-wrap items-center gap-x-2 text-xs text-steel">
        {crumbs.map((c, i) => (
          <li key={`${c.label}-${i}`} className="flex items-center gap-2">
            {i > 0 && <span aria-hidden="true">/</span>}
            {c.href && i < crumbs.length - 1 ? (
              <Link to={c.href} className="hover:text-ink hover:underline">{c.label}</Link>
            ) : (
              <span aria-current={i === crumbs.length - 1 ? 'page' : undefined} className="text-ink">{c.label}</span>
            )}
          </li>
        ))}
      </ol>
    </nav>
  );
}

type SortKey = 'relevance' | (typeof SORTS)[number];

function currentSort(params: URLSearchParams, query: string): SortKey {
  const s = params.get('sort');
  const all: readonly string[] = ['relevance', ...SORTS];
  if (s && all.includes(s)) return s as SortKey;
  return query ? 'relevance' : 'recommended';
}

function withoutPage(params: URLSearchParams) {
  const p = new URLSearchParams(params);
  p.delete('page');
  return p.toString();
}

function withParam(params: URLSearchParams, key: string, value: string) {
  const p = new URLSearchParams(params);
  p.delete('page');
  p.set(key, value);
  return p.toString();
}

function activeChips(params: URLSearchParams, facets: Facets | undefined, t: TFunction) {
  const chips: Array<{ key: string; value: string; label: string }> = [];
  const lookup = (values: Array<{ value: string; label: string }> | undefined, v: string) => values?.find((x) => x.value === v)?.label ?? v;
  for (const key of MULTI_KEYS) {
    for (const v of readMulti(params, key)) {
      let label = v;
      if (key === 'brand') label = lookup(facets?.brands, v);
      if (key === 'gender') label = lookup(facets?.genders, v);
      if (key === 'width') label = lookup(facets?.widths, v);
      if (key === 'colour') label = t(`colours.${v}`, { defaultValue: v });
      if (key === 'size') {
        const [system, size] = v.split(':');
        const group = facets?.sizes.find((s) => s.system === system);
        label = t('filters.sizeChip', { size, system: group?.label ?? system });
      }
      chips.push({ key, value: v, label });
    }
  }
  const price = params.get('price');
  if (price) chips.push({ key: 'price', value: price, label: lookup(facets?.prices, price) });
  if (params.get('sale') === 'true') chips.push({ key: 'sale', value: 'true', label: t('filters.onSale') });
  if (params.get('available') === 'true') chips.push({ key: 'available', value: 'true', label: t('filters.inStock') });
  if (params.get('category')) chips.push({ key: 'category', value: params.get('category') ?? '', label: params.get('category') ?? '' });
  return chips;
}
