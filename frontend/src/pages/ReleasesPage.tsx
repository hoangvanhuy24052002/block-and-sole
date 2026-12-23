import { Link, useSearchParams } from 'react-router';
import { useTranslation } from 'react-i18next';
import { ArrowRight } from 'lucide-react';
import { Badge } from '@/components/ui/Badge';
import { Button } from '@/components/ui/Button';
import { EmptyState, ErrorState, Skeleton } from '@/components/ui/States';
import { cn } from '@/lib/cn';
import { usePageTitle } from '@/lib/usePageTitle';
import { formatPrice } from '@/features/catalog/format';
import { ProductImage } from '@/features/catalog/components/ProductImage';
import { CountdownBlocks, CountdownText } from '@/features/releases/Countdown';
import { ReleaseStatusBadge } from '@/features/releases/ReleasePanel';
import { dayParts, formatClock, formatMonth, formatReleaseTime } from '@/features/releases/format';
import { useReleaseCalendar } from '@/features/releases/queries';
import type { CalendarItem } from '@/features/releases/types';

/**
 * The release calendar (spec section 17). Campaign feel: the next release opens the page as a split panel
 * with wide uppercase type running up the left edge; below, releases grouped by month with a date tile each.
 */
export function ReleasesPage() {
  const { t } = useTranslation();
  const [params, setParams] = useSearchParams();
  const view = params.get('view') === 'past' ? 'past' : 'upcoming';
  const pages = Math.max(1, Math.min(10, Number(params.get('pages')) || 1));
  usePageTitle(t('releases.title'));
  const calendar = useReleaseCalendar(view, pages);

  const all = calendar.data?.items ?? [];
  const total = calendar.data?.total ?? 0;
  const featured = view === 'upcoming' ? all.find((i) => i.status === 'UPCOMING') : undefined;

  const setView = (next: 'upcoming' | 'past') => {
    const p = new URLSearchParams(params);
    if (next === 'past') p.set('view', 'past');
    else p.delete('view');
    p.delete('pages');
    setParams(p, { replace: true, preventScrollReset: true });
  };

  return (
    <div className="pb-16">
      {featured ? <Featured item={featured} /> : (
        <header className="mx-auto max-w-[90rem] px-4 pt-10 pb-4 sm:px-8">
          <h1 className="font-wide text-4xl uppercase md:text-6xl">{t('releases.title')}</h1>
          <p className="mt-3 max-w-xl text-steel">{t('releases.intro')}</p>
        </header>
      )}

      <div className="mx-auto max-w-[90rem] px-4 sm:px-8">
        <div className="flex flex-wrap items-center justify-between gap-4 border-b border-line py-5">
          <div role="group" aria-label={t('releases.viewLabel')} className="flex gap-2">
            {(['upcoming', 'past'] as const).map((v) => (
              <button
                key={v}
                type="button"
                aria-pressed={view === v}
                onClick={() => setView(v)}
                className={cn('rounded-control border px-4 py-2 text-sm font-semibold',
                  view === v ? 'border-ink bg-ink text-paper' : 'border-line hover:border-ink')}
              >
                {t(`releases.views.${v}`)}
              </button>
            ))}
          </div>
          {calendar.isSuccess && <p className="text-sm text-steel">{t('releases.count', { count: total })}</p>}
        </div>

        {calendar.isPending ? (
          <div className="flex flex-col gap-4 py-8">
            {[0, 1, 2].map((i) => <Skeleton key={i} className="h-32 w-full" />)}
          </div>
        ) : calendar.isError ? (
          <div className="py-12">
            <ErrorState title={t('errors.loadFailed')} body={calendar.error.message} onRetry={() => void calendar.refetch()} />
          </div>
        ) : all.length === 0 ? (
          <div className="py-12">
            <EmptyState
              title={view === 'upcoming' ? t('releases.emptyUpcoming') : t('releases.emptyPast')}
              body={t('releases.emptyBody')}
              action={<Link to="/new-arrivals" className="font-semibold underline underline-offset-4">{t('releases.shopNew')}</Link>}
            />
          </div>
        ) : (
          <>
            <MonthGroups items={all} />
            {all.length < total && pages < 10 && (
              <div className="flex justify-center pt-8">
                <Button
                  variant="secondary"
                  loading={calendar.isFetching && calendar.isPlaceholderData}
                  onClick={() => {
                    const p = new URLSearchParams(params);
                    p.set('pages', String(pages + 1));
                    setParams(p, { replace: true, preventScrollReset: true });
                  }}
                >
                  {t('catalog.loadMore')}
                </Button>
              </div>
            )}
          </>
        )}
      </div>
    </div>
  );
}

/** The next release, split edge to edge: the shoe on off-white, and a curb panel with the countdown. */
function Featured({ item }: { item: CalendarItem }) {
  const { t } = useTranslation();
  const href = `/products/${item.slug}?colour=${encodeURIComponent(item.styleCode)}`;
  return (
    <section aria-labelledby="releases-title" className="grid md:grid-cols-2">
      <div className="relative flex aspect-square items-center justify-center bg-offwhite md:aspect-auto md:min-h-[34rem]">
        <ProductImage image={item.image} sizes="(min-width: 768px) 50vw, 100vw" priority className="object-contain" />
      </div>
      <div className="relative flex min-h-[26rem] flex-col justify-between gap-8 bg-curb p-6 text-ink md:pl-24 md:pr-10 md:py-10">
        <h1
          id="releases-title"
          className="font-wide text-3xl uppercase leading-none md:absolute md:bottom-10 md:left-6 md:origin-bottom-left md:-rotate-90 md:translate-x-[2.25rem] md:whitespace-nowrap md:text-5xl"
        >
          {t('releases.title')}
        </h1>
        <div className="flex flex-col gap-2 md:items-end md:text-right">
          <p className="text-xs font-bold uppercase tracking-[0.2em]">{t('releases.next')}</p>
          <p className="font-wide text-3xl uppercase leading-tight md:text-5xl">{item.productName}</p>
          <p className="text-sm font-semibold">{item.brand} · {item.colourway}</p>
        </div>
        <div className="flex flex-col gap-4 md:ml-auto md:w-full md:max-w-sm">
          <p className="text-sm">
            <time dateTime={item.releaseAt} className="font-semibold">{formatReleaseTime(item.releaseAt)}</time>
            {' · '}{formatPrice(item.price)}
          </p>
          <CountdownBlocks to={item.releaseAt} tone="curb" />
          <Link
            to={href}
            className="inline-flex h-12 items-center justify-center gap-2 rounded-control bg-ink px-5 text-sm font-semibold text-paper hover:bg-charcoal"
          >
            {t('releases.viewRelease')}
            <ArrowRight aria-hidden="true" className="size-4" />
          </Link>
        </div>
      </div>
    </section>
  );
}

function MonthGroups({ items }: { items: CalendarItem[] }) {
  const groups: { month: string; items: CalendarItem[] }[] = [];
  for (const item of items) {
    const month = item.status === 'DELAYED' ? '' : formatMonth(item.releaseAt);
    const last = groups.at(-1);
    if (last && last.month === month) last.items.push(item);
    else groups.push({ month, items: [item] });
  }
  return (
    <div className="flex flex-col gap-10 pt-8">
      {groups.map((g) => <MonthGroup key={g.month || 'delayed'} month={g.month} items={g.items} />)}
    </div>
  );
}

function MonthGroup({ month, items }: { month: string; items: CalendarItem[] }) {
  const { t } = useTranslation();
  return (
    <section aria-label={month || t('releases.status.DELAYED')}>
      <h2 className="mb-4 font-wide text-xl uppercase">{month || t('releases.status.DELAYED')}</h2>
      <ul className="flex flex-col divide-y divide-line border-y border-line">
        {items.map((item) => <ReleaseRow key={item.styleCode} item={item} />)}
      </ul>
    </section>
  );
}

function ReleaseRow({ item }: { item: CalendarItem }) {
  const { t } = useTranslation();
  const href = `/products/${item.slug}?colour=${encodeURIComponent(item.styleCode)}`;
  const parts = dayParts(item.releaseAt);
  const dated = item.status !== 'DELAYED';
  return (
    <li className="relative grid grid-cols-[4.5rem_5.5rem_1fr] items-center gap-3 py-4 sm:grid-cols-[5.5rem_8rem_1fr_auto] sm:gap-6">
      <div
        aria-hidden="true"
        className={cn('flex aspect-square flex-col items-center justify-center',
          item.status === 'UPCOMING' ? 'bg-ink text-paper' : 'border border-ink text-ink')}
      >
        {dated ? (
          <>
            <span className="text-[0.65rem] font-bold uppercase tracking-[0.15em]">{parts.month}</span>
            <span className="font-wide text-2xl leading-none sm:text-3xl">{parts.day}</span>
            <span className="text-[0.65rem] font-semibold uppercase">{parts.weekday}</span>
          </>
        ) : <span className="text-center font-wide text-lg leading-tight">{t('releases.tba')}</span>}
      </div>
      <div className="aspect-square overflow-hidden bg-offwhite">
        <ProductImage image={item.image} sizes="8rem" />
      </div>
      <div className="flex min-w-0 flex-col gap-1">
        <p className="text-xs font-bold uppercase tracking-[0.15em]">{item.brand}</p>
        <h3 className="font-semibold leading-snug">
          <Link to={href} className="after:absolute after:inset-0 focus-visible:outline-none focus-visible:after:outline-2 focus-visible:after:outline-offset-2 focus-visible:after:outline-ink">
            {item.productName}
          </Link>
        </h3>
        <p className="text-sm text-steel">{item.colourway} · {formatPrice(item.price)}</p>
        <p className="flex flex-wrap items-center gap-2 text-sm">
          <ReleaseStatusBadge status={item.status} />
          {item.method === 'DRAW' && <Badge tone="accent">{t('releases.drawBadge')}</Badge>}
          {dated && <time dateTime={item.releaseAt}>{formatClock(item.releaseAt)}</time>}
          {item.status === 'UPCOMING' && <CountdownText to={item.releaseAt} className="font-semibold" />}
        </p>
        {item.method === 'DRAW' && item.drawPhase === 'NOT_OPEN' && item.entryOpensAt && (
          <p className="text-xs font-semibold">{t('releases.drawEntriesFrom', { time: formatReleaseTime(item.entryOpensAt) })}</p>
        )}
        {item.membersOnly && <p className="text-xs text-steel">{t('releases.membersOnlyShort')}</p>}
      </div>
      <span aria-hidden="true" className="hidden items-center gap-1 text-sm font-semibold sm:inline-flex">
        {t('releases.view')} <ArrowRight className="size-4" />
      </span>
    </li>
  );
}
