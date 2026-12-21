import { useState } from 'react';
import { Link } from 'react-router';
import { useTranslation } from 'react-i18next';
import { Award } from 'lucide-react';
import { Badge } from '@/components/ui/Badge';
import { Button } from '@/components/ui/Button';
import { buttonClasses } from '@/components/ui/buttonStyles';
import { EmptyState, ErrorState, Skeleton } from '@/components/ui/States';
import { usePageTitle } from '@/lib/usePageTitle';
import { errorMessage } from '@/features/auth/formErrors';
import { useSession } from '@/features/auth/queries';
import { formatPrice } from '@/features/catalog/format';
import { BlockGrid } from '@/features/rewards/BlockGrid';
import { formatPoints } from '@/features/rewards/format';
import { useMyRewards, useRewardsHistory, useRewardsProgram } from '@/features/rewards/queries';
import type { ActivityView, LevelView, ProgramView } from '@/features/rewards/types';
import { intlLocale } from '@/lib/locale';

function formatDay(iso: string): string {
  return new Intl.DateTimeFormat(intlLocale(), { dateStyle: 'medium', timeZone: 'America/Toronto' }).format(new Date(iso));
}

/** What each level gives; benefits add up as levels rise. */
function LevelBenefits({ level, program }: { level: LevelView; program: ProgramView }) {
  const { t } = useTranslation();
  const items = [
    t('rewards.benefit.points', { count: level.pointsPerDollar }),
    t('rewards.benefit.birthday', { points: formatPoints(program.birthdayBonus) }),
    t('rewards.benefit.offers'),
  ];
  if (level.freeExpress) items.push(t('rewards.benefit.freeExpress'));
  else if (level.freeStandard) items.push(t('rewards.benefit.freeStandard'));
  if (level.code === 'GOLD' || level.code === 'ELITE') items.push(t('rewards.benefit.earlySales'));
  if (level.code === 'ELITE' && program.earlyReleaseMinutes > 0) {
    items.push(t('rewards.benefit.earlyReleases', { count: program.earlyReleaseMinutes }));
  }
  return (
    <ul className="flex list-disc flex-col gap-1 pl-5 text-sm">
      {items.map((item) => <li key={item}>{item}</li>)}
    </ul>
  );
}

function LevelCards({ program, current }: { program: ProgramView; current?: string }) {
  const { t } = useTranslation();
  return (
    <ul className="grid gap-4 sm:grid-cols-2 xl:grid-cols-4">
      {program.levels.map((level) => (
        <li key={level.code} className={`flex flex-col gap-3 rounded-card border p-5 ${level.code === current ? 'border-ink' : 'border-line'}`}>
          <div className="flex items-start justify-between gap-2">
            <h3 className="text-lg font-bold">{level.name}</h3>
            {level.code === current && <Badge tone="dark">{t('rewards.yourLevel')}</Badge>}
          </div>
          <p className="text-sm text-steel">
            {level.spend > 0 ? t('rewards.spendToReach', { amount: formatPrice(level.spend) }) : t('rewards.joinLevel')}
          </p>
          <LevelBenefits level={level} program={program} />
        </li>
      ))}
    </ul>
  );
}

function HowItWorks({ program }: { program: ProgramView }) {
  const { t } = useTranslation();
  return (
    <dl className="grid gap-6 sm:grid-cols-3">
      <div>
        <dt className="font-semibold">{t('rewards.how.earnTitle')}</dt>
        <dd className="mt-1 text-sm text-steel">{t('rewards.how.earn')}</dd>
      </div>
      <div>
        <dt className="font-semibold">{t('rewards.how.spendTitle')}</dt>
        <dd className="mt-1 text-sm text-steel">
          {t('rewards.how.spend', { points: formatPoints(program.redeemPoints), amount: formatPrice(program.redeemValue), percent: program.redeemMaxPercent })}
        </dd>
      </div>
      <div>
        <dt className="font-semibold">{t('rewards.how.bonusTitle')}</dt>
        <dd className="mt-1 text-sm text-steel">
          {t('rewards.how.bonus', {
            signup: formatPoints(program.signupBonus), review: formatPoints(program.reviewBonus),
            limit: program.reviewMonthlyLimit, birthday: formatPoints(program.birthdayBonus),
          })}
        </dd>
      </div>
      <div className="sm:col-span-3">
        <dt className="font-semibold">{t('rewards.how.keepTitle')}</dt>
        <dd className="mt-1 text-sm text-steel">{t('rewards.how.keep', { months: program.expiryMonths })}</dd>
      </div>
    </dl>
  );
}

/** /rewards: the program, open to everyone. */
export function RewardsPage() {
  const { t } = useTranslation();
  usePageTitle(t('rewards.title'));
  const program = useRewardsProgram();
  const { data: session } = useSession();
  const member = session?.user?.permissions.includes('rewards.use') ?? false;
  const signedIn = session?.user !== undefined && session.user !== null;

  return (
    <div className="mx-auto flex max-w-6xl flex-col gap-10 px-4 py-10 sm:px-8 lg:py-16">
      <header className="flex flex-col gap-4">
        <p className="text-sm font-semibold uppercase tracking-wide text-steel">{t('rewards.eyebrow')}</p>
        <h1 className="text-4xl">{t('rewards.title')}</h1>
        <p className="max-w-2xl text-steel">{t('rewards.intro')}</p>
        <div className="flex flex-wrap gap-3">
          {member ? (
            <Link to="/account/rewards" className={buttonClasses('primary')}>{t('rewards.seeMine')}</Link>
          ) : !signedIn ? (
            <>
              <Link to="/register" className={buttonClasses('primary')}>{t('rewards.join')}</Link>
              <Link to="/sign-in?next=%2Faccount%2Frewards" className={buttonClasses('secondary')}>{t('rewards.signIn')}</Link>
            </>
          ) : null}
        </div>
      </header>
      {program.isPending ? (
        <div aria-busy="true" className="grid gap-4 sm:grid-cols-4"><Skeleton className="h-48" /><Skeleton className="h-48" /><Skeleton className="h-48" /><Skeleton className="h-48" /></div>
      ) : program.isError ? (
        <ErrorState title={t('errors.loadFailed')} body={errorMessage(t, program.error)} onRetry={() => void program.refetch()} />
      ) : (
        <>
          <section aria-labelledby="levels-heading" className="flex flex-col gap-4">
            <h2 id="levels-heading" className="text-2xl">{t('rewards.levelsTitle')}</h2>
            <p className="text-sm text-steel">{t('rewards.levelsIntro')}</p>
            <LevelCards program={program.data} />
          </section>
          <section aria-labelledby="how-heading" className="flex flex-col gap-4 border-t border-line pt-8">
            <h2 id="how-heading" className="text-2xl">{t('rewards.how.title')}</h2>
            <HowItWorks program={program.data} />
          </section>
        </>
      )}
    </div>
  );
}

function HistoryList({ items }: { items: ActivityView[] }) {
  const { t } = useTranslation();
  return (
    <ul className="flex flex-col divide-y divide-line rounded-card border border-line">
      {items.map((a) => (
        <li key={a.id} className="flex items-start justify-between gap-4 p-4 text-sm">
          <div className="min-w-0">
            <p className="font-semibold">{t(`rewards.kind.${a.kind}`)}</p>
            <p className="text-steel">
              {formatDay(a.createdAt)}
              {a.orderNumber && <> · <Link to={`/account/orders/${a.orderNumber}`} className="underline underline-offset-4 hover:text-ink">{a.orderNumber}</Link></>}
            </p>
            {a.note && <p className="mt-1 break-words text-steel">{a.note}</p>}
          </div>
          <div className="shrink-0 text-right">
            <p className={`font-bold ${a.points < 0 ? 'text-brick' : 'text-moss'}`}>{a.points > 0 ? '+' : '−'}{formatPoints(Math.abs(a.points))}</p>
            <p className="text-xs text-steel">{t('rewards.balanceAfter', { points: formatPoints(a.balanceAfter) })}</p>
          </div>
        </li>
      ))}
    </ul>
  );
}

/** /account/rewards: the member's level, points, progress and history. */
export function AccountRewardsPage() {
  const { t } = useTranslation();
  usePageTitle(t('rewards.mine'));
  const mine = useMyRewards();
  const program = useRewardsProgram();
  const [page, setPage] = useState(1);
  const later = useRewardsHistory(page);

  if (mine.isPending || program.isPending) {
    return <div aria-busy="true" className="flex flex-col gap-3"><Skeleton className="h-8 w-48" /><Skeleton className="h-40" /></div>;
  }
  if (mine.isError || program.isError) {
    const error = mine.error ?? program.error;
    return <ErrorState title={t('errors.loadFailed')} body={errorMessage(t, error)}
      onRetry={() => { void mine.refetch(); void program.refetch(); }} />;
  }
  const { summary } = mine.data;
  const history = page === 1 ? mine.data.history : later.data ?? mine.data.history;
  const pages = Math.max(1, Math.ceil(history.total / history.pageSize));
  const levels = program.data.levels;
  const current = levels.find((l) => l.code === summary.level);
  const next = levels.find((l) => l.code === summary.nextLevel);

  return (
    <section aria-labelledby="rewards-heading" className="flex flex-col gap-8">
      <div>
        <h1 id="rewards-heading" className="text-2xl">{t('rewards.mine')}</h1>
        <p className="mt-1 text-sm text-steel">{t('rewards.mineIntro')} <Link to="/rewards" className="underline underline-offset-4 hover:text-ink">{t('rewards.howLink')}</Link></p>
      </div>

      <div className="grid gap-4 sm:grid-cols-3">
        <div className="rounded-card bg-offwhite p-5">
          <p className="text-sm text-steel">{t('rewards.level')}</p>
          <p className="mt-1 text-2xl font-bold">{current?.name}</p>
          <p className="text-sm text-steel">{t('rewards.benefit.points', { count: summary.pointsPerDollar })}</p>
        </div>
        <div className="rounded-card bg-offwhite p-5">
          <p className="text-sm text-steel">{t('rewards.points')}</p>
          <p className="mt-1 text-2xl font-bold">{formatPoints(summary.balance)}</p>
          <p className="text-sm text-steel">{t('rewards.worth', { amount: formatPrice(summary.value) })}</p>
        </div>
        <div className="rounded-card bg-offwhite p-5">
          <p className="text-sm text-steel">{t('rewards.spend12')}</p>
          <p className="mt-1 text-2xl font-bold">{formatPrice(summary.spend)}</p>
          <p className="text-sm text-steel">
            {next && summary.spendToNext !== undefined
              ? t('rewards.toNext', { amount: formatPrice(summary.spendToNext), level: next.name })
              : t('rewards.topLevel')}
          </p>
        </div>
      </div>

      <div className="flex flex-col gap-3">
        <h2 className="text-lg font-bold">{t('rewards.progress')}</h2>
        <BlockGrid levels={levels} spend={summary.spend} level={summary.level} />
        <p className="text-sm text-steel">{t('rewards.levelRolls')}</p>
      </div>

      <ul className="flex flex-col gap-2 text-sm">
        {summary.expiresAt && <li>{t('rewards.expires', { date: formatDay(summary.expiresAt), months: program.data.expiryMonths })}</li>}
        {!summary.birthdayOnFile && (
          <li>
            {t('rewards.addBirthday', { points: formatPoints(program.data.birthdayBonus) })}{' '}
            <Link to="/account" className="font-semibold underline underline-offset-4">{t('rewards.addBirthdayLink')}</Link>
          </li>
        )}
      </ul>

      <section aria-labelledby="history-heading" className="flex flex-col gap-3">
        <h2 id="history-heading" className="text-lg font-bold">{t('rewards.history')}</h2>
        {history.items.length === 0 ? (
          <EmptyState icon={<Award aria-hidden="true" className="size-8" />} title={t('rewards.emptyTitle')} body={t('rewards.emptyBody')}
            action={<Link to="/" className={buttonClasses('primary')}>{t('rewards.shop')}</Link>} />
        ) : (
          <>
            <HistoryList items={history.items} />
            {pages > 1 && (
              <nav aria-label={t('rewards.pagination')} className="flex items-center justify-between gap-3">
                <Button variant="secondary" disabled={page <= 1} onClick={() => setPage(page - 1)}>{t('orders.previous')}</Button>
                <span className="text-sm text-steel">{t('orders.pageOf', { page, pages })}</span>
                <Button variant="secondary" disabled={page >= pages} onClick={() => setPage(page + 1)}>{t('orders.next')}</Button>
              </nav>
            )}
          </>
        )}
      </section>
    </section>
  );
}
