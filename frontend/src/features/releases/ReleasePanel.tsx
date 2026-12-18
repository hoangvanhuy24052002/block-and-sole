import { useEffect, useRef } from 'react';
import { Link, useLocation, useNavigate, useSearchParams } from 'react-router';
import { useTranslation } from 'react-i18next';
import { Bell, BellOff, ShoppingBag, Ticket } from 'lucide-react';
import { Badge } from '@/components/ui/Badge';
import { Button } from '@/components/ui/Button';
import { toast } from '@/components/ui/toast-store';
import { errorMessage } from '@/features/auth/formErrors';
import { useSession } from '@/features/auth/queries';
import { CountdownBlocks } from './Countdown';
import { formatClock, formatReleaseTime } from './format';
import { useEnterDraw, useToggleReminder, useWithdrawDraw } from './queries';
import type { ColourwayRelease, ReleaseStatus } from './types';

const STATUS_TONE: Record<ReleaseStatus, 'dark' | 'accent' | 'neutral' | 'sale'> = {
  UPCOMING: 'dark',
  AVAILABLE: 'accent',
  SOLD_OUT: 'neutral',
  DELAYED: 'neutral',
  CANCELLED: 'sale',
};

export function ReleaseStatusBadge({ status, className }: { status: ReleaseStatus; className?: string }) {
  const { t } = useTranslation();
  return <Badge tone={STATUS_TONE[status]} className={className}>{t(`releases.status.${status}`)}</Badge>;
}

/** True when the signed-in account may set reminders (customers; not staff-only accounts). */
function useCanRemind() {
  const session = useSession();
  return {
    pending: session.isPending,
    signedIn: session.data?.authenticated ?? false,
    can: session.data?.user?.permissions.includes('wishlist.manage') ?? false,
    confirmed: session.data?.user?.permissions.includes('review.write') ?? false,
  };
}

/**
 * The release block of the product page (D81–D86): status, release time, a block-grid countdown, the purchase
 * limit, who may buy, Elite Collector early access, and "Notify me" while it is not on sale.
 */
export function ReleasePanel({ slug, release, skewMs, onOpened, selected, onNeedSize }: {
  slug: string;
  release: ColourwayRelease;
  skewMs: number;
  onOpened: () => void;
  /** The size chosen on the page, for entering a draw. */
  selected?: { sku: string; label: string };
  onNeedSize?: () => void;
}) {
  const { t } = useTranslation();
  const drawing = release.method === 'DRAW' && release.drawPhase !== 'CLOSED'
    && release.status !== 'CANCELLED' && release.status !== 'DELAYED';
  const counting = !drawing && (release.status === 'UPCOMING' || release.reason === 'NOT_OPEN') && !release.canBuy;
  const countTo = release.reason === 'NOT_OPEN' ? release.opensAt : release.releaseAt;

  return (
    <section aria-labelledby="release-title" className="flex flex-col gap-4 border border-ink p-4 sm:p-5">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h2 id="release-title" className="font-wide text-sm uppercase tracking-[0.15em]">
          {t(release.method === 'DRAW' ? 'releases.draw.panelTitle' : 'releases.panelTitle')}
        </h2>
        <ReleaseStatusBadge status={release.status} />
      </div>

      {release.status === 'CANCELLED' ? (
        <p className="text-sm">{t('releases.cancelledBody')}</p>
      ) : release.status === 'DELAYED' ? (
        <p className="text-sm">{t('releases.delayedBody')}</p>
      ) : (
        <p className="text-sm">
          <span className="text-steel">{release.status === 'UPCOMING' ? t('releases.dropsOn') : t('releases.droppedOn')} </span>
          <time dateTime={release.releaseAt} className="font-semibold">{formatReleaseTime(release.releaseAt)}</time>
        </p>
      )}
      {release.note && release.status !== 'UPCOMING' && <p className="text-sm text-steel">{release.note}</p>}

      {counting && <CountdownBlocks to={countTo} skewMs={skewMs} onDone={onOpened} tone="dark" />}

      <ul className="flex flex-col gap-1 text-sm">
        <li>{t('releases.limit', { count: release.purchaseLimit })}</li>
        {release.membersOnly && <li>{t('releases.membersOnly')}</li>}
        {release.earlyAccess && release.status === 'UPCOMING' && (
          <li className="font-semibold">
            <span className="mr-1.5 inline-block bg-curb px-1.5 py-0.5 text-xs font-bold uppercase text-ink">{t('releases.elite')}</span>
            {t('releases.earlyFrom', { time: formatClock(release.opensAt) })}
          </li>
        )}
        {release.bought > 0 && <li className="text-steel">{t('releases.bought', { count: release.bought })}</li>}
      </ul>

      {drawing
        ? <DrawBlock slug={slug} release={release} skewMs={skewMs} onChange={onOpened} selected={selected} onNeedSize={onNeedSize} />
        : <ReleaseAction slug={slug} release={release} />}
    </section>
  );
}

/**
 * A draw (D87–D90): entries open, then close at the release time and the draw runs once with equal odds. Shows
 * the countdown for the current step, the customer's entry (enter, change size, withdraw) and the result: a
 * held pair to pay for from the bag within 24 hours, a waitlist place, or not selected.
 */
function DrawBlock({ slug, release, skewMs, onChange, selected, onNeedSize }: {
  slug: string;
  release: ColourwayRelease;
  skewMs: number;
  onChange: () => void;
  selected?: { sku: string; label: string };
  onNeedSize?: () => void;
}) {
  const { t } = useTranslation();
  const location = useLocation();
  const account = useCanRemind();
  const enter = useEnterDraw(slug);
  const withdraw = useWithdrawDraw(slug);
  const phase = release.drawPhase ?? 'NOT_OPEN';
  const entry = release.entry;
  const next = `${location.pathname}${location.search}`;

  const submit = () => {
    if (!selected) {
      onNeedSize?.();
      return;
    }
    enter.mutate({ styleCode: release.styleCode, sku: selected.sku }, {
      onSuccess: () => toast.success(t(entry ? 'releases.draw.changed' : 'releases.draw.entered', { size: selected.label })),
      onError: (error) => toast.error(errorMessage(t, error)),
    });
  };
  const leave = () => withdraw.mutate(release.styleCode, {
    onSuccess: () => toast.success(t('releases.draw.withdrawn')),
    onError: (error) => toast.error(errorMessage(t, error)),
  });

  return (
    <div className="flex flex-col gap-4">
      <ol className="grid grid-cols-3 border border-line text-xs">
        {(['enter', 'draw', 'pay'] as const).map((step, i) => {
          const current = (step === 'enter' && (phase === 'NOT_OPEN' || phase === 'OPEN'))
            || (step === 'draw' && phase === 'DRAWING') || (step === 'pay' && phase === 'RESULTS');
          return (
            <li key={step} aria-current={current ? 'step' : undefined}
              className={`flex flex-col gap-0.5 p-2 ${i > 0 ? 'border-l border-line' : ''} ${current ? 'bg-ink text-paper' : ''}`}>
              <span className="font-wide text-base leading-none">{i + 1}</span>
              <span className="font-semibold">{t(`releases.draw.steps.${step}`)}</span>
            </li>
          );
        })}
      </ol>

      {phase === 'NOT_OPEN' && release.entryOpensAt && (
        <>
          <p className="text-sm">
            <span className="text-steel">{t('releases.draw.entriesOpen')} </span>
            <time dateTime={release.entryOpensAt} className="font-semibold">{formatReleaseTime(release.entryOpensAt)}</time>
          </p>
          <CountdownBlocks to={release.entryOpensAt} skewMs={skewMs} onDone={onChange} tone="dark" />
          <NotifyButton slug={slug} target={{ kind: 'release', styleCode: release.styleCode }} on={release.reminderSet} />
        </>
      )}

      {phase === 'OPEN' && (
        <>
          <p className="text-sm">
            <span className="text-steel">{t('releases.draw.entriesClose')} </span>
            <time dateTime={release.releaseAt} className="font-semibold">{formatReleaseTime(release.releaseAt)}</time>
          </p>
          <CountdownBlocks to={release.releaseAt} skewMs={skewMs} onDone={onChange} tone="dark" />
          {entry && (
            <p className="border-l-4 border-curb bg-curb-soft p-3 text-sm font-semibold" role="status">
              {t('releases.draw.yourEntry', { size: entry.size })}
            </p>
          )}
          {account.pending ? null : !account.signedIn ? (
            <Link to={`/sign-in?next=${encodeURIComponent(next)}`}
              className="inline-flex h-12 items-center justify-center rounded-control bg-ink px-5 text-sm font-semibold text-paper hover:bg-charcoal">
              {t('releases.draw.signInToEnter')}
            </Link>
          ) : !account.can ? (
            <p className="text-sm text-steel">{t('releases.draw.customersOnly')}</p>
          ) : !account.confirmed ? (
            <p className="text-sm font-semibold">{t('releases.draw.confirmEmail')}</p>
          ) : release.bought >= release.purchaseLimit ? (
            <p className="text-sm font-semibold">{t('releases.limitReached')}</p>
          ) : entry ? (
            <div className="flex flex-col gap-2">
              {selected && selected.sku !== entry.sku && (
                <Button size="lg" fullWidth onClick={submit} loading={enter.isPending}>
                  {t('releases.draw.changeTo', { size: selected.label })}
                </Button>
              )}
              <Button variant="secondary" size="lg" fullWidth onClick={leave} loading={withdraw.isPending}>
                {t('releases.draw.withdraw')}
              </Button>
            </div>
          ) : (
            <Button size="lg" fullWidth onClick={submit} loading={enter.isPending}>
              <Ticket aria-hidden="true" className="size-5" />
              {selected ? t('releases.draw.enterWith', { size: selected.label }) : t('releases.draw.enter')}
            </Button>
          )}
        </>
      )}

      {phase === 'DRAWING' && <p className="text-sm font-semibold" role="status">{t('releases.draw.drawing')}</p>}

      {phase === 'RESULTS' && (
        entry ? <DrawResult entry={entry} /> : <p className="text-sm">{t('releases.draw.resultsOut')}</p>
      )}

      <Link to="/help/draws" className="self-start text-sm font-semibold underline underline-offset-4">
        {t('releases.draw.rules')}
      </Link>
    </div>
  );
}

function DrawResult({ entry }: { entry: NonNullable<ColourwayRelease['entry']> }) {
  const { t } = useTranslation();
  if (entry.status === 'WON' || entry.status === 'OFFERED') {
    return (
      <div className="flex flex-col gap-3 border-l-4 border-curb bg-curb-soft p-3" role="status">
        <p className="font-wide text-lg uppercase">{t(entry.status === 'WON' ? 'releases.draw.won' : 'releases.draw.offered')}</p>
        <p className="text-sm">
          {t('releases.draw.heldUntil', { size: entry.size })}{' '}
          {entry.payBy && <time dateTime={entry.payBy} className="font-semibold">{formatReleaseTime(entry.payBy)}</time>}
        </p>
        <Link to="/bag"
          className="inline-flex h-12 items-center justify-center gap-2 rounded-control bg-ink px-5 text-sm font-semibold text-paper hover:bg-charcoal">
          <ShoppingBag aria-hidden="true" className="size-5" />
          {t('releases.draw.goToBag')}
        </Link>
      </div>
    );
  }
  const text = entry.status === 'WAITLIST'
    ? t('releases.draw.waitlist', { position: entry.waitlistPosition ?? 1, size: entry.size })
    : t(`releases.draw.result.${entry.status as 'ENTERED' | 'PURCHASED' | 'EXPIRED' | 'NOT_SELECTED'}`);
  return <p className="text-sm font-semibold" role="status">{text}</p>;
}

/** What the visitor can do now when the release can't be bought: be reminded, sign in, or nothing. */
function ReleaseAction({ slug, release }: { slug: string; release: ColourwayRelease }) {
  const { t } = useTranslation();
  const location = useLocation();
  const account = useCanRemind();
  if (release.canBuy) return null;
  if (release.reason === 'MEMBERS_ONLY') {
    if (account.signedIn) return <p className="text-sm font-semibold">{t('releases.confirmEmail')}</p>;
    const next = `${location.pathname}${location.search}`;
    return (
      <Link
        to={`/sign-in?next=${encodeURIComponent(next)}`}
        className="inline-flex h-12 items-center justify-center rounded-control bg-ink px-5 text-sm font-semibold text-paper hover:bg-charcoal"
      >
        {t('releases.signInToBuy')}
      </Link>
    );
  }
  if (release.reason === 'OVER_LIMIT') return <p className="text-sm font-semibold">{t('releases.limitReached')}</p>;
  if (release.status === 'UPCOMING' || release.status === 'DELAYED') {
    return <NotifyButton slug={slug} target={{ kind: 'release', styleCode: release.styleCode }} on={release.reminderSet} />;
  }
  return null;
}

type Target = { kind: 'release'; styleCode: string } | { kind: 'restock'; sku: string };

/**
 * "Notify me" (release) or "Email me when it's back" (sold-out size). Visitors sign in and come back
 * ({@code ?notify=release} or {@code ?notify=restock&sku=}); the reminder is then set once.
 */
export function NotifyButton({ slug, target, on }: { slug: string; target: Target; on: boolean }) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const [params, setParams] = useSearchParams();
  const account = useCanRemind();
  const toggle = useToggleReminder(slug);
  const resumed = useRef(false);

  const pending = params.get('notify');
  const pendingSku = params.get('sku');
  const matches = pending === target.kind && (target.kind === 'release' || pendingSku === target.sku);
  useEffect(() => {
    if (!matches || !account.can || resumed.current) return;
    resumed.current = true;
    toggle.mutate({ target, on: true }, {
      onSuccess: () => toast.success(t(target.kind === 'release' ? 'releases.reminderSet' : 'releases.restockSet')),
      onError: (error) => toast.error(errorMessage(t, error)),
    });
    setParams((current) => {
      const next = new URLSearchParams(current);
      next.delete('notify');
      next.delete('sku');
      return next;
    }, { replace: true });
  }, [matches, account.can, target, toggle, setParams, t]);

  if (account.pending) return null;
  if (account.signedIn && !account.can) return null;

  const onClick = () => {
    if (!account.signedIn) {
      const back = new URLSearchParams(params);
      back.set('notify', target.kind);
      if (target.kind === 'restock') back.set('sku', target.sku);
      void navigate(`/sign-in?next=${encodeURIComponent(`/products/${slug}?${back.toString()}`)}`);
      return;
    }
    toggle.mutate({ target, on: !on }, {
      onSuccess: () => toast.success(t(on ? 'releases.reminderOff'
        : target.kind === 'release' ? 'releases.reminderSet' : 'releases.restockSet')),
      onError: (error) => toast.error(errorMessage(t, error)),
    });
  };

  const Icon = on ? BellOff : Bell;
  return (
    <Button variant={target.kind === 'release' && !on ? 'primary' : 'secondary'} size="lg" fullWidth onClick={onClick}
      loading={toggle.isPending} aria-pressed={account.signedIn ? on : undefined}>
      <Icon aria-hidden="true" className="size-5" />
      {target.kind === 'release'
        ? (on ? t('releases.reminderOn') : t('releases.notifyMe'))
        : (on ? t('releases.restockOn') : t('releases.restockButton'))}
    </Button>
  );
}
