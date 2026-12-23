import { Suspense, lazy, useEffect, useMemo, useRef, useState } from 'react';
import { Link, useParams, useSearchParams } from 'react-router';
import { useTranslation } from 'react-i18next';
import { Ruler, Truck } from 'lucide-react';
import { Dialog } from '@/components/ui/Dialog';
import { SizeGrid } from '@/components/ui/SizeGrid';
import { ErrorState, Skeleton } from '@/components/ui/States';
import { ApiError } from '@/lib/api';
import { cn } from '@/lib/cn';
import { usePageTitle } from '@/lib/usePageTitle';
import { useSiteInfo } from '@/features/site/useSiteInfo';
import { useAvailability, useProduct, useSizeChart } from '@/features/catalog/queries';
import { rememberProduct } from '@/features/catalog/recentlyViewed';
import type { SizeRow, VariantView } from '@/features/catalog/types';
import { formatRelease } from '@/features/catalog/format';
import { Gallery } from '@/features/catalog/components/Gallery';
import { Price } from '@/features/catalog/components/Price';
import { ProductImage } from '@/features/catalog/components/ProductImage';
import { ProductRail } from '@/features/catalog/components/ProductRail';
import { RecentlyViewed } from '@/features/catalog/components/RecentlyViewed';
import { SizeTables } from '@/features/catalog/components/SizeTables';
import { Breadcrumbs } from './ProductListPage';
import { NotFoundPage } from './ErrorPages';
import { WishlistButton } from '@/features/wishlist/WishlistButton';
import { AddToBag } from '@/features/cart/AddToBag';
import { NotifyButton, ReleasePanel } from '@/features/releases/ReleasePanel';
import { useProductRelease } from '@/features/releases/queries';

type DisplaySystem = 'US' | 'EU' | 'UK' | 'CM';
const SHOE_SYSTEMS = new Set(['US_M', 'US_W', 'US_Y', 'US_C']);

// Reviews sit below the fold, so their code loads separately.
const ReviewsSection = lazy(() => import('@/features/reviews/ReviewsSection').then((m) => ({ default: m.ReviewsSection })));

export function ProductPage() {
  const { slug = '' } = useParams();
  const valid = /^[a-z0-9]+(-[a-z0-9]+)*$/.test(slug);
  if (!valid) return <NotFoundPage />;
  return <ProductView key={slug} slug={slug} />;
}

function ProductView({ slug }: { slug: string }) {
  const { t } = useTranslation();
  const [params, setParams] = useSearchParams();
  const product = useProduct(slug);
  const availability = useAvailability(slug);
  const releaseView = useProductRelease(slug);
  const site = useSiteInfo();
  const [size, setSize] = useState<string | null>(null);
  const [width, setWidth] = useState<string | null>(null);
  const [system, setSystem] = useState<DisplaySystem>('US');
  const [guideOpen, setGuideOpen] = useState(false);
  const [needSize, setNeedSize] = useState(false);
  const sizesRef = useRef<HTMLDivElement>(null);
  const chart = useSizeChart(true);
  usePageTitle(product.data ? (product.data.seoTitle ?? `${product.data.brand.name} ${product.data.name}`) : t('catalog.loading'));

  useEffect(() => {
    if (product.data) rememberProduct(product.data.slug);
  }, [product.data]);

  const colourways = product.data?.colourways ?? [];
  const colour = colourways.find((c) => c.styleCode === params.get('colour')) ?? colourways[0];
  const widths = useMemo(() => [...new Set(colour?.variants.map((v) => v.width) ?? [])], [colour]);
  const activeWidth = width && widths.includes(width) ? width : (widths.includes('STANDARD') ? 'STANDARD' : widths[0]);
  const variants = (colour?.variants ?? []).filter((v) => v.width === activeWidth);
  const stock = new Map((availability.data?.skus ?? []).map((s) => [s.sku, s]));
  const isShoe = variants.some((v) => SHOE_SYSTEMS.has(v.sizeSystem));
  const oneSize = variants.length === 1 && variants[0]?.sizeSystem === 'ONE_SIZE';
  const selected = oneSize ? variants[0] : variants.find((v) => v.sku === size);
  const selectedStock = selected ? stock.get(selected.sku) : undefined;

  if (product.error instanceof ApiError && product.error.status === 404) return <NotFoundPage />;
  // A failed recheck keeps the page the customer is reading (I29).
  if (product.error && !product.data) {
    return (
      <div className="mx-auto max-w-[90rem] px-4 py-16 sm:px-8">
        <ErrorState title={t('errors.loadFailed')} body={product.error.message} onRetry={() => void product.refetch()} />
      </div>
    );
  }
  if (!product.data || !colour) {
    return (
      // Same boxes as the loaded page (breadcrumb row, then the gallery grid), so nothing moves when it arrives.
      <div className="mx-auto max-w-[90rem] px-4 pb-16 sm:px-8">
        <div className="h-12" />
        <div className="grid gap-8 lg:grid-cols-[1.2fr_1fr] lg:gap-14">
          <Skeleton className="aspect-square w-full" />
          <div className="flex flex-col gap-4">
            <Skeleton className="h-4 w-24" />
            <Skeleton className="h-10 w-3/4" />
            <Skeleton className="h-6 w-24" />
            <Skeleton className="h-40 w-full" />
          </div>
        </div>
      </div>
    );
  }

  const p = product.data;
  const release = releaseView.data?.releases.find((r) => r.styleCode === colour.styleCode);
  // Server time minus this device's: countdowns follow the server clock that opens sales (D81).
  const skewMs = releaseView.data ? new Date(releaseView.data.serverTime).getTime() - releaseView.dataUpdatedAt : 0;
  const canBuy = release ? release.canBuy : !p.comingSoon;
  const releaseWaiting = release && (release.status === 'UPCOMING' || release.status === 'DELAYED'
    || release.status === 'CANCELLED' || (release.method === 'DRAW' && release.drawPhase !== 'CLOSED'));
  const restockOn = selected ? (releaseView.data?.restockAlerts ?? []).includes(selected.sku) : false;
  const sizeLabel = (v: VariantView) => (isShoe ? convert(v, system, chart.data?.rows) : v.size);

  return (
    <div className="mx-auto max-w-[90rem] px-4 pb-16 sm:px-8">
      <Breadcrumbs crumbs={p.breadcrumbs} />
      <div className="grid gap-8 lg:grid-cols-[1.2fr_1fr] lg:gap-14">
        <Gallery key={colour.styleCode} images={colour.images} productName={`${p.brand.name} ${p.name}`} />

        <div className="flex flex-col gap-6 lg:sticky lg:top-32 lg:self-start">
          <div className="flex flex-col gap-2">
            <Link to={`/brands/${p.brand.slug}`} className="self-start text-xs font-bold uppercase tracking-[0.15em] hover:underline">
              {p.brand.name}
            </Link>
            <h1 className="font-wide text-3xl md:text-4xl">{p.name}</h1>
            <Price price={colour.price} regularPrice={colour.regularPrice} discountPercent={colour.discountPercent} size="lg" />
            {!release && p.comingSoon && p.releaseAt && (
              <p className="rounded-control bg-ink px-3 py-2 text-sm font-semibold text-paper">
                {t('product.releases', { date: formatRelease(p.releaseAt) })} · <Countdown to={p.releaseAt} />
              </p>
            )}
          </div>

          <div className="flex flex-col gap-3 border-t border-line pt-5">
            <p className="text-sm">
              <span className="text-steel">{t('product.colour')}: </span>
              <span className="font-semibold">{colour.name}</span>
              <span className="text-steel"> · {colour.styleCode}</span>
            </p>
            {colourways.length > 1 && (
              <ul className="flex flex-wrap gap-2" aria-label={t('product.colours')}>
                {colourways.map((c) => {
                  const thumb = c.images[0];
                  const on = c.styleCode === colour.styleCode;
                  return (
                    <li key={c.styleCode}>
                      <button
                        type="button"
                        aria-pressed={on}
                        aria-label={c.name}
                        onClick={() => {
                          const next = new URLSearchParams(params);
                          next.set('colour', c.styleCode);
                          setParams(next, { replace: true, preventScrollReset: true });
                          setSize(null);
                        }}
                        className={cn('block size-16 overflow-hidden bg-offwhite ring-1', on ? 'ring-2 ring-ink' : 'ring-line hover:ring-ink')}
                      >
                        {thumb && <ProductImage image={thumb} sizes="64px" alt="" />}
                      </button>
                    </li>
                  );
                })}
              </ul>
            )}
          </div>

          {widths.length > 1 && (
            <fieldset className="flex flex-col gap-2">
              <legend className="mb-2 text-sm font-semibold">{t('product.width')}</legend>
              <div className="flex gap-2">
                {widths.map((w) => (
                  <label key={w} className={cn('cursor-pointer rounded-control border px-4 py-2 text-sm', w === activeWidth ? 'border-ink bg-ink text-paper' : 'border-line')}>
                    <input
                      type="radio"
                      name="width"
                      value={w}
                      checked={w === activeWidth}
                      onChange={() => {
                        setWidth(w);
                        setSize(null);
                      }}
                      className="sr-only"
                    />
                    {t(`product.widths.${w as 'NARROW' | 'STANDARD' | 'WIDE' | 'EXTRA_WIDE'}`)}
                  </label>
                ))}
              </div>
            </fieldset>
          )}

          {variants.length > 0 && !(variants.length === 1 && variants[0]?.sizeSystem === 'ONE_SIZE') && (
            <div ref={sizesRef} className="flex flex-col gap-3">
              <div className="flex items-center justify-between gap-3">
                {isShoe ? (
                  <label className="flex items-center gap-2 text-sm">
                    <span className="font-semibold">{t('product.sizeSystem')}</span>
                    <select
                      value={system}
                      onChange={(e) => setSystem(e.target.value as DisplaySystem)}
                      className="rounded-control border border-line bg-paper px-2 py-1"
                    >
                      {(['US', 'EU', 'UK', 'CM'] as const).map((s) => <option key={s} value={s}>{s}</option>)}
                    </select>
                  </label>
                ) : <span />}
                <button
                  type="button"
                  onClick={() => setGuideOpen(true)}
                  aria-haspopup="dialog"
                  className="inline-flex items-center gap-1.5 rounded-control text-sm font-semibold underline underline-offset-4"
                >
                  <Ruler aria-hidden="true" className="size-4" />
                  {t('product.sizeGuide')}
                </button>
              </div>
              <SizeGrid
                legend={t('product.chooseSize')}
                options={variants.map((v) => ({
                  value: v.sku,
                  label: sizeLabel(v),
                  available: availability.isSuccess ? stock.get(v.sku)?.state !== 'SOLD_OUT' : true,
                }))}
                value={size}
                onChange={(value) => {
                  setSize(value);
                  setNeedSize(false);
                }}
                soldOutLabel={t('catalog.soldOut')}
                name="size"
              />
              <p className="min-h-5 text-sm" aria-live="polite">
                {needSize && !selected && <span className="font-semibold text-brick">{t('bag.chooseSizeFirst')}</span>}
                {selectedStock?.state === 'LOW' && selectedStock.remaining !== undefined && (
                  <span className="font-semibold text-brick">{t('product.onlyLeft', { count: selectedStock.remaining })}</span>
                )}
                {selected && selectedStock?.state === 'IN_STOCK' && <span className="text-moss">{t('product.inStock')}</span>}
                {selectedStock?.state === 'SOLD_OUT' && <span className="text-steel">{t('product.sizeSoldOut')}</span>}
                {availability.isError && <span className="text-steel">{t('product.stockUnavailable')}</span>}
              </p>
            </div>
          )}

          {release && (
            <ReleasePanel
              slug={p.slug}
              release={release}
              skewMs={skewMs}
              onOpened={() => {
                void releaseView.refetch();
                void product.refetch();
              }}
              selected={selected ? { sku: selected.sku, label: sizeLabel(selected) } : undefined}
              onNeedSize={() => {
                setNeedSize(true);
                sizesRef.current?.querySelector<HTMLInputElement>('input[type="radio"]')?.focus();
              }}
            />
          )}

          {canBuy && variants.length > 0 && (
            <AddToBag
              key={selected?.sku ?? 'none'}
              sku={selected?.sku ?? null}
              soldOut={selectedStock?.state === 'SOLD_OUT'}
              remaining={selectedStock?.state === 'LOW' ? selectedStock.remaining : undefined}
              limit={release ? Math.max(1, release.purchaseLimit - release.bought) : undefined}
              onNeedSize={() => {
                setNeedSize(true);
                sizesRef.current?.querySelector<HTMLInputElement>('input[type="radio"]')?.focus();
              }}
            />
          )}

          {selected && selectedStock?.state === 'SOLD_OUT' && !releaseWaiting && (
            <NotifyButton slug={p.slug} target={{ kind: 'restock', sku: selected.sku }} on={restockOn} />
          )}

          <WishlistButton slug={p.slug} styleCode={colour.styleCode} sku={selected?.sku ?? null} />

          {site.data && (
            <p className="flex items-start gap-2 border-t border-line pt-5 text-sm">
              <Truck aria-hidden="true" className="mt-0.5 size-4 shrink-0" />
              {site.data.deliveryNote}
            </p>
          )}

          <div className="flex flex-col border-t border-line">
            <Details title={t('product.details')} open>
              <p lang={p.descriptionLang} className="whitespace-pre-line text-sm text-steel">{p.description}</p>
            </Details>
            <Details title={t('product.materialsFit')}>
              <dl className="grid grid-cols-[auto_1fr] gap-x-6 gap-y-2 text-sm">
                {(
                  [
                    ['upper', p.specs.upperMaterial],
                    ['sole', p.specs.soleMaterial],
                    ['closure', p.specs.closure],
                    ['cushioning', p.specs.cushioning],
                    ['activity', p.specs.activity],
                    ['waterproof', p.specs.waterproof ? t('product.yes') : undefined],
                    ['fit', p.specs.fitNote],
                  ] as const
                )
                  .filter(([, v]) => v)
                  .map(([k, v]) => (
                    <div key={k} className="contents">
                      <dt className="text-steel">{t(`product.spec.${k}`)}</dt>
                      <dd>{v}</dd>
                    </div>
                  ))}
              </dl>
            </Details>
          </div>
        </div>
      </div>

      <Suspense fallback={<Skeleton className="mx-auto my-12 h-48 max-w-[90rem]" />}>
        <ReviewsSection slug={p.slug} productName={`${p.brand.name} ${p.name}`} />
      </Suspense>

      <ProductRail id="related" title={t('product.related')} products={p.related} />
      <RecentlyViewed exclude={p.slug} />

      <SizeGuideDialog open={guideOpen} onClose={() => setGuideOpen(false)} rows={chart.data?.rows ?? []} />
    </div>
  );
}

function Details({ title, children, open = false }: { title: string; children: React.ReactNode; open?: boolean }) {
  return (
    <details open={open} className="group border-b border-line py-4">
      <summary className="flex cursor-pointer list-none items-center justify-between text-sm font-semibold uppercase tracking-wide [&::-webkit-details-marker]:hidden">
        {title}
        <span aria-hidden="true" className="text-lg leading-none transition-transform group-open:rotate-45">+</span>
      </summary>
      <div className="pt-3">{children}</div>
    </details>
  );
}

/** Shows a US size in the chosen system, using the size chart. Unknown conversions stay US. */
function convert(v: VariantView, system: DisplaySystem, rows: SizeRow[] | undefined) {
  if (system === 'US') return v.size;
  const row = rows?.find((r) => r.system === v.sizeSystem && r.label === v.size);
  const value = system === 'EU' ? row?.eu : system === 'UK' ? row?.uk : row?.cm;
  return value === undefined || value === null ? v.size : String(value);
}

function Countdown({ to }: { to: string }) {
  const { t } = useTranslation();
  const [now, setNow] = useState(() => Date.now());
  useEffect(() => {
    const id = window.setInterval(() => setNow(Date.now()), 60_000);
    return () => window.clearInterval(id);
  }, []);
  const ms = Math.max(0, new Date(to).getTime() - now);
  const days = Math.floor(ms / 86_400_000);
  const hours = Math.floor((ms % 86_400_000) / 3_600_000);
  const minutes = Math.floor((ms % 3_600_000) / 60_000);
  return <span>{t('product.countdown', { days, hours, minutes })}</span>;
}

export function SizeGuideDialog({ open, onClose, rows }: { open: boolean; onClose: () => void; rows: SizeRow[] }) {
  const { t } = useTranslation();
  return (
    <Dialog open={open} onClose={onClose} title={t('sizeGuide.title')} description={t('sizeGuide.intro')}>
      <SizeTables rows={rows} />
    </Dialog>
  );
}
