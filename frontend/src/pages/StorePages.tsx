import { useState } from 'react';
import { Link, useParams, useSearchParams } from 'react-router';
import { useTranslation } from 'react-i18next';
import { Clock, MapPin, Navigation, Phone, Search, Store } from 'lucide-react';
import { Badge } from '@/components/ui/Badge';
import { Button } from '@/components/ui/Button';
import { TextField } from '@/components/ui/Field';
import { EmptyState, ErrorState, Skeleton } from '@/components/ui/States';
import { usePageTitle } from '@/lib/usePageTitle';
import { errorMessage } from '@/features/auth/formErrors';
import { StoreMap } from '@/features/stores/StoreMap';
import { formatStoreDate, formatStoreTime, zoneLabel } from '@/features/stores/format';
import { useStore, useStoreSearch, useStoreStock } from '@/features/stores/queries';
import type { StockLevel, StoreImage, StoreSummary, TodayHours } from '@/features/stores/types';

/** "Open until 8:00 p.m." / "Closed today" / "Opens at 10:00 a.m.", in the store's own time. */
function TodayLine({ today, timeZone }: { today: TodayHours; timeZone: string }) {
  const { t } = useTranslation();
  const zone = zoneLabel(timeZone);
  let text: string;
  if (!today.opensAt || !today.closesAt) text = t('stores.closedToday');
  else if (today.openNow) text = t('stores.openUntil', { time: formatStoreTime(today.closesAt), zone });
  else text = t('stores.hoursToday', { opens: formatStoreTime(today.opensAt), closes: formatStoreTime(today.closesAt), zone });
  return (
    <p className="flex flex-wrap items-center gap-2 text-sm">
      <Clock aria-hidden="true" className="size-4 text-steel" />
      {today.openNow ? <Badge tone="success">{t('stores.openNow')}</Badge> : <Badge>{t('stores.closedNow')}</Badge>}
      <span>{text}</span>
      {today.note && <span className="text-steel">({today.note})</span>}
    </p>
  );
}

function Address({ store }: { store: StoreSummary }) {
  return (
    <address className="text-sm not-italic leading-6">
      {store.addressLine1}
      {store.addressLine2 && <>, {store.addressLine2}</>}
      <br />
      {store.city}, {store.province} {store.postalCode}
    </address>
  );
}

function StorePhoto({ image, className, sizes }: { image: StoreImage; className?: string; sizes: string }) {
  return (
    <img src={image.url} srcSet={image.srcSet} sizes={sizes} width={image.width} height={image.height} alt={image.alt}
      loading="lazy" className={className} />
  );
}

function StoreCard({ store }: { store: StoreSummary }) {
  const { t } = useTranslation();
  return (
    <li className="flex flex-col overflow-hidden rounded-card border border-line bg-paper sm:flex-row">
      {store.image && (
        <StorePhoto image={store.image} sizes="(min-width: 640px) 240px, 100vw"
          className="aspect-[4/3] w-full bg-offwhite object-cover sm:w-60" />
      )}
      <div className="flex flex-1 flex-col gap-3 p-5">
        <div className="flex flex-wrap items-start justify-between gap-2">
          <h2 className="text-lg font-bold">
            <Link to={`/stores/${store.slug}`} className="underline-offset-4 hover:underline">{store.name}</Link>
          </h2>
          {store.offersPickup && <Badge tone="dark">{t('stores.pickup')}</Badge>}
        </div>
        <Address store={store} />
        <TodayLine today={store.today} timeZone={store.timeZone} />
        <div className="mt-auto flex flex-wrap gap-x-5 gap-y-2 text-sm font-semibold">
          <Link to={`/stores/${store.slug}`} className="underline underline-offset-4">{t('stores.details')}</Link>
          <a href={store.directionsUrl} target="_blank" rel="noreferrer" className="inline-flex items-center gap-1 underline underline-offset-4">
            <Navigation aria-hidden="true" className="size-4" />
            {t('stores.directions')}
            <span className="sr-only">{t('stores.opensNewTab')}</span>
          </a>
          {store.phone && (
            <a href={`tel:${store.phone.replace(/[^0-9+]/g, '')}`} className="inline-flex items-center gap-1 underline underline-offset-4">
              <Phone aria-hidden="true" className="size-4" />
              {store.phone}
            </a>
          )}
        </div>
      </div>
    </li>
  );
}

/** /stores: search by city or postal code. Works without any map provider (D93). */
export function StoresPage() {
  const { t } = useTranslation();
  usePageTitle(t('stores.title'));
  const [params, setParams] = useSearchParams();
  const q = params.get('q') ?? '';
  const [draft, setDraft] = useState(q);
  const search = useStoreSearch(q);

  return (
    <div className="mx-auto max-w-6xl px-4 py-10 sm:px-8 lg:py-14">
      <header className="flex flex-col gap-2">
        <h1 className="font-wide text-3xl md:text-4xl">{t('stores.title')}</h1>
        <p className="max-w-2xl text-steel">{t('stores.intro')}</p>
      </header>
      <form role="search" className="mt-6 flex max-w-xl items-start gap-3"
        onSubmit={(e) => {
          e.preventDefault();
          const next = draft.trim();
          setParams(next ? { q: next } : {}, { replace: true });
        }}>
        <div className="flex-1">
          <TextField label={t('stores.searchLabel')} hint={t('stores.searchHint')} value={draft} maxLength={80}
            autoComplete="postal-code" onChange={(e) => setDraft(e.target.value)} />
        </div>
        <Button type="submit" className="mt-[1.625rem]">
          <Search aria-hidden="true" className="size-4" />
          {t('stores.search')}
        </Button>
      </form>

      <div className="mt-6 grid gap-8 lg:grid-cols-[1fr_auto]">
        <section aria-live="polite" aria-busy={search.isFetching} aria-label={t('stores.results')}>
          {search.isPending ? (
            <div className="flex flex-col gap-4"><Skeleton className="h-40" /><Skeleton className="h-40" /></div>
          ) : search.isError ? (
            <ErrorState title={t('errors.loadFailed')} body={errorMessage(t, search.error)} onRetry={() => void search.refetch()} />
          ) : search.data.stores.length === 0 ? (
            <EmptyState icon={<Store aria-hidden="true" className="size-8" />} title={t('stores.noneTitle')}
              body={t('stores.noneBody')}
              action={q ? <Button variant="secondary" onClick={() => { setDraft(''); setParams({}, { replace: true }); }}>{t('stores.showAll')}</Button> : undefined} />
          ) : (
            <>
              <p className="mb-3 text-sm text-steel">
                {t(`stores.matched.${search.data.matchedBy}`, { count: search.data.stores.length, q })}
              </p>
              <ul className="flex flex-col gap-4">
                {search.data.stores.map((s) => <StoreCard key={s.slug} store={s} />)}
              </ul>
            </>
          )}
        </section>
        {search.data && search.data.stores.length > 0 && <StoreMap stores={search.data.stores} />}
      </div>
    </div>
  );
}

const DAY_KEYS = ['mon', 'tue', 'wed', 'thu', 'fri', 'sat', 'sun'] as const;
const LEVEL_TONE: Record<StockLevel, 'success' | 'accent' | 'neutral'> = { IN_STOCK: 'success', LOW: 'accent', OUT: 'neutral' };

/** /stores/:slug */
export function StorePage() {
  const { t } = useTranslation();
  const { slug = '' } = useParams();
  const detail = useStore(slug);
  usePageTitle(detail.data?.store.name ?? t('stores.title'));

  if (detail.isPending) {
    return <div aria-busy="true" className="mx-auto flex max-w-5xl flex-col gap-4 px-4 py-10 sm:px-8"><Skeleton className="h-10 w-72" /><Skeleton className="h-64" /></div>;
  }
  if (detail.isError) {
    return (
      <div className="mx-auto max-w-5xl px-4 py-10 sm:px-8">
        <ErrorState title={t('stores.notFound')} body={errorMessage(t, detail.error)} onRetry={() => void detail.refetch()} />
      </div>
    );
  }
  const { store, week, upcomingHolidays, images, description } = detail.data;
  const zone = zoneLabel(store.timeZone);
  return (
    <div className="mx-auto max-w-5xl px-4 py-10 sm:px-8 lg:py-14">
      <Link to="/stores" className="text-sm font-semibold underline underline-offset-4">{t('stores.back')}</Link>
      <header className="mt-4 flex flex-col gap-3">
        <h1 className="font-wide text-3xl md:text-4xl">{store.name}</h1>
        <TodayLine today={store.today} timeZone={store.timeZone} />
      </header>

      {images.length > 0 && (
        <ul className="mt-6 grid gap-3 sm:grid-cols-2" aria-label={t('stores.photos')}>
          {images.map((img, i) => (
            <li key={img.id} className={i === 0 ? 'sm:col-span-2' : undefined}>
              <StorePhoto image={img} sizes={i === 0 ? '(min-width: 1024px) 960px, 100vw' : '(min-width: 640px) 50vw, 100vw'}
                className="aspect-[16/9] w-full rounded-card bg-offwhite object-cover" />
            </li>
          ))}
        </ul>
      )}

      <div className="mt-8 grid gap-8 md:grid-cols-2">
        <section aria-labelledby="store-visit" className="flex flex-col gap-3">
          <h2 id="store-visit" className="text-xl font-bold">{t('stores.visit')}</h2>
          <p className="flex gap-2"><MapPin aria-hidden="true" className="mt-1 size-4 shrink-0 text-steel" /><Address store={store} /></p>
          <div className="flex flex-wrap gap-x-5 gap-y-2 text-sm font-semibold">
            <a href={store.directionsUrl} target="_blank" rel="noreferrer" className="inline-flex items-center gap-1 underline underline-offset-4">
              <Navigation aria-hidden="true" className="size-4" />
              {t('stores.directions')}
              <span className="sr-only">{t('stores.opensNewTab')}</span>
            </a>
            {store.phone && (
              <a href={`tel:${store.phone.replace(/[^0-9+]/g, '')}`} className="inline-flex items-center gap-1 underline underline-offset-4">
                <Phone aria-hidden="true" className="size-4" />
                {store.phone}
              </a>
            )}
          </div>
          <p className="text-sm">{store.offersPickup ? t('stores.pickupYes') : t('stores.pickupNo')}</p>
          {description && <p className="whitespace-pre-line text-sm text-steel">{description}</p>}
        </section>

        <section aria-labelledby="store-hours" className="flex flex-col gap-3">
          <h2 id="store-hours" className="text-xl font-bold">{t('stores.hours')}</h2>
          <p className="text-xs text-steel">{t('stores.localTime', { zone })}</p>
          <table className="w-full text-sm">
            <caption className="sr-only">{t('stores.weekly')}</caption>
            <tbody>
              {week.map((d) => (
                <tr key={d.day} className="border-b border-line last:border-0">
                  <th scope="row" className="py-2 text-left font-medium">{t(`stores.days.${DAY_KEYS[d.day - 1] ?? 'mon'}`)}</th>
                  <td className="py-2 text-right">
                    {d.opensAt && d.closesAt ? `${formatStoreTime(d.opensAt)} – ${formatStoreTime(d.closesAt)}` : t('stores.closed')}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
          {upcomingHolidays.length > 0 && (
            <div className="rounded-card bg-offwhite p-4">
              <h3 className="text-sm font-bold">{t('stores.holidays')}</h3>
              <ul className="mt-2 flex flex-col gap-1 text-sm">
                {upcomingHolidays.map((h) => (
                  <li key={h.id} className="flex flex-wrap justify-between gap-2">
                    <span>{formatStoreDate(h.date)} · {h.note}</span>
                    <span>{h.opensAt && h.closesAt ? `${formatStoreTime(h.opensAt)} – ${formatStoreTime(h.closesAt)}` : t('stores.closed')}</span>
                  </li>
                ))}
              </ul>
            </div>
          )}
        </section>
      </div>

      <StockLookup slug={store.slug} />
    </div>
  );
}

/** Checks one product's sizes at this store. The product is named by the slug in its page address or by pasting that address. */
function StockLookup({ slug }: { slug: string }) {
  const { t } = useTranslation();
  const [draft, setDraft] = useState('');
  const [product, setProduct] = useState<string | null>(null);
  const [invalid, setInvalid] = useState<string | null>(null);
  const stock = useStoreStock(slug, product);
  return (
    <section aria-labelledby="store-stock" className="mt-10 flex flex-col gap-4 border-t border-line pt-8">
      <div>
        <h2 id="store-stock" className="text-xl font-bold">{t('stores.stockTitle')}</h2>
        <p className="mt-1 text-sm text-steel">{t('stores.stockIntro')}</p>
      </div>
      <form className="flex max-w-xl items-start gap-3" noValidate
        onSubmit={(e) => {
          e.preventDefault();
          const match = /(?:\/products\/)?([a-z0-9]+(?:-[a-z0-9]+)*)\/?(?:[?#].*)?$/.exec(draft.trim().toLowerCase());
          if (!match) {
            setInvalid(t('stores.stockInvalid'));
            return;
          }
          setInvalid(null);
          setProduct(match[1] ?? null);
        }}>
        <div className="flex-1">
          <TextField label={t('stores.stockLabel')} hint={t('stores.stockHint')} value={draft} maxLength={300}
            error={invalid ?? undefined} onChange={(e) => setDraft(e.target.value)} />
        </div>
        <Button type="submit" variant="secondary" className="mt-[1.625rem]" loading={stock.isFetching}>{t('stores.check')}</Button>
      </form>
      <div aria-live="polite">
        {stock.isError && <p role="alert" className="text-sm font-medium text-brick">{errorMessage(t, stock.error)}</p>}
        {stock.data && (
          <div className="flex flex-col gap-4">
            <p className="font-semibold">
              <Link to={`/products/${stock.data.productSlug}`} className="underline underline-offset-4">{stock.data.brand} {stock.data.productName}</Link>
            </p>
            {stock.data.colours.map((c) => (
              <div key={c.styleCode}>
                <h3 className="text-sm font-bold">{c.name} <span className="font-normal text-steel">{c.styleCode}</span></h3>
                <ul className="mt-2 flex flex-wrap gap-2">
                  {c.sizes.map((s) => (
                    <li key={s.sku} className="flex items-center gap-2 rounded-control border border-line px-3 py-1.5 text-sm">
                      <span className="font-medium">{s.size}</span>
                      <Badge tone={LEVEL_TONE[s.level]}>{t(`stores.level.${s.level}`)}</Badge>
                    </li>
                  ))}
                </ul>
              </div>
            ))}
            <p className="text-xs text-steel">{t('stores.stockNote')}</p>
          </div>
        )}
      </div>
    </section>
  );
}
