import { useState } from 'react';
import { Link, useSearchParams } from 'react-router';
import { useTranslation } from 'react-i18next';
import { Flag, MessageSquareWarning } from 'lucide-react';
import { Badge } from '@/components/ui/Badge';
import { Button } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { TextAreaField } from '@/components/ui/Field';
import { EmptyState, Skeleton } from '@/components/ui/States';
import { toast } from '@/components/ui/toast-store';
import { AdminPageHeader, LoadError, Pagination, Panel } from '@/features/admin/components';
import { formatDateTime, saveErrorMessage } from '@/features/admin/format';
import { useModerate, useModerationQueue, type ModerationAction } from '@/features/admin/queries';
import type { ModerationFilter, ModerationReview } from '@/features/admin/types';
import { Stars } from '@/features/reviews/Stars';
import { cn } from '@/lib/cn';

const FILTERS: readonly ModerationFilter[] = ['reported', 'hidden', 'all'];

function isFilter(value: string | null): value is ModerationFilter {
  return value !== null && (FILTERS as readonly string[]).includes(value);
}

/**
 * Review moderation (D43): reported reviews first. Hiding needs a reason the author sees; reviews are never
 * hidden for being negative.
 */
export function ReviewsModerationPage() {
  const { t } = useTranslation();
  const [params, setParams] = useSearchParams();
  const raw = params.get('filter');
  const filter: ModerationFilter = isFilter(raw) ? raw : 'reported';
  const page = Math.max(1, Number(params.get('page')) || 1);
  const queue = useModerationQueue(filter, page);
  const [hiding, setHiding] = useState<ModerationReview | null>(null);

  return (
    <div className="grid gap-6 [&>*]:min-w-0">
      <AdminPageHeader title={t('admin.reviews.title')} description={t('admin.reviews.intro')} />

      <nav aria-label={t('admin.reviews.filterLabel')} className="flex flex-wrap gap-2">
        {FILTERS.map((f) => (
          <Link
            key={f}
            to={`?filter=${f}`}
            aria-current={f === filter ? 'page' : undefined}
            className={cn('inline-flex h-10 items-center rounded-control border px-4 text-sm font-semibold',
              f === filter ? 'border-ink bg-ink text-paper' : 'border-line bg-paper hover:border-ink')}
          >
            {t(`admin.reviews.filters.${f}`)}
          </Link>
        ))}
      </nav>

      {queue.isPending ? (
        <div aria-busy="true" className="grid gap-4">
          {[0, 1, 2].map((n) => <Skeleton key={n} className="h-40 w-full" />)}
        </div>
      ) : queue.isError ? (
        <LoadError error={queue.error} onRetry={() => void queue.refetch()} />
      ) : queue.data.items.length === 0 ? (
        <Panel>
          <EmptyState icon={<MessageSquareWarning className="size-8" aria-hidden="true" />}
            title={t(`admin.reviews.empty.${filter}`)} />
        </Panel>
      ) : (
        <>
          <p className="text-sm text-steel" aria-live="polite">{t('admin.reviews.count', { count: queue.data.total })}</p>
          <ul className="grid gap-4">
            {queue.data.items.map((review) => (
              <ReviewCard key={review.id} review={review} onHide={() => setHiding(review)} />
            ))}
          </ul>
          <Pagination page={queue.data.page} pageSize={queue.data.pageSize} total={queue.data.total}
            onPage={(next) => setParams({ filter, page: String(next) })} />
        </>
      )}

      <Dialog open={hiding !== null} onClose={() => setHiding(null)} title={t('admin.reviews.hideTitle')}
        description={t('admin.reviews.hideBody')}>
        {hiding && <HideForm review={hiding} onDone={() => setHiding(null)} />}
      </Dialog>
    </div>
  );
}

function ReviewCard({ review, onHide }: { review: ModerationReview; onHide: () => void }) {
  const { t } = useTranslation();
  const moderate = useModerate();
  const run = (action: ModerationAction, success: string) =>
    moderate.mutate(action, {
      onSuccess: () => toast.success(success),
      onError: (error) => toast.error(saveErrorMessage(t, error)),
    });
  const openReports = review.reports.filter((r) => !r.resolved);

  return (
    <li>
      <Panel className="p-5">
        <div className="flex flex-wrap items-start justify-between gap-3">
          <div>
            <Link to={`/products/${review.productSlug}`} className="font-semibold underline-offset-4 hover:underline">
              {review.productName}
            </Link>
            <div className="mt-1 flex flex-wrap items-center gap-3 text-sm text-steel">
              <Stars value={review.rating} />
              <span>{t('admin.reviews.byLine', { author: review.author, date: formatDateTime(review.createdAt) })}</span>
            </div>
          </div>
          <div className="flex flex-wrap gap-2">
            <Badge tone={review.status === 'HIDDEN' ? 'sale' : 'success'}>{t(`admin.reviews.status.${review.status}`)}</Badge>
            {review.openReports > 0 && (
              <Badge tone="accent">
                <Flag className="mr-1 inline size-3" aria-hidden="true" />
                {t('admin.reviews.openReports', { count: review.openReports })}
              </Badge>
            )}
          </div>
        </div>

        {review.title && <h2 className="mt-4 text-lg font-semibold">{review.title}</h2>}
        <p className="mt-1 whitespace-pre-line">{review.body}</p>

        {review.status === 'HIDDEN' && review.hiddenReason && (
          <p className="mt-3 rounded-control bg-brick-soft p-3 text-sm">
            <span className="font-semibold">{t('admin.reviews.hiddenReason')}</span> {review.hiddenReason}
          </p>
        )}

        {openReports.length > 0 && (
          <div className="mt-4 rounded-control border border-line p-3">
            <h3 className="text-sm font-semibold">{t('admin.reviews.reportsTitle')}</h3>
            <ul className="mt-2 grid gap-2 text-sm">
              {openReports.map((report, i) => (
                <li key={`${report.createdAt}-${i}`}>
                  <span className="font-medium">{t(`reviews.reasons.${report.reason}`)}</span>
                  <span className="text-steel"> · {formatDateTime(report.createdAt)}</span>
                  {report.note && <p className="text-steel">“{report.note}”</p>}
                </li>
              ))}
            </ul>
          </div>
        )}

        <div className="mt-4 flex flex-wrap gap-2 border-t border-line pt-4">
          {review.status === 'PUBLISHED' ? (
            <Button variant="danger" size="sm" onClick={onHide}>{t('admin.reviews.hide')}</Button>
          ) : (
            <Button variant="secondary" size="sm" loading={moderate.isPending}
              onClick={() => run({ kind: 'restore', id: review.id }, t('admin.reviews.restored'))}>
              {t('admin.reviews.restore')}
            </Button>
          )}
          {review.status === 'PUBLISHED' && review.openReports > 0 && (
            <Button variant="secondary" size="sm" loading={moderate.isPending}
              onClick={() => run({ kind: 'dismiss', id: review.id }, t('admin.reviews.dismissed'))}>
              {t('admin.reviews.dismiss')}
            </Button>
          )}
        </div>
      </Panel>
    </li>
  );
}

function HideForm({ review, onDone }: { review: ModerationReview; onDone: () => void }) {
  const { t } = useTranslation();
  const moderate = useModerate();
  const [reason, setReason] = useState('');
  const [error, setError] = useState<string | undefined>();

  return (
    <form
      noValidate
      className="grid gap-4"
      onSubmit={(event) => {
        event.preventDefault();
        const text = reason.trim();
        if (!text) {
          setError(t('admin.reviews.reasonRequired'));
          return;
        }
        moderate.mutate({ kind: 'hide', id: review.id, reason: text }, {
          onSuccess: () => {
            toast.success(t('admin.reviews.hidden'));
            onDone();
          },
          onError: (err) => setError(saveErrorMessage(t, err)),
        });
      }}
    >
      <TextAreaField
        label={t('admin.reviews.reason')}
        hint={t('admin.reviews.reasonHint')}
        required
        rows={3}
        maxLength={300}
        value={reason}
        error={error}
        onChange={(e) => setReason(e.target.value)}
      />
      <div className="flex flex-wrap gap-3">
        <Button type="submit" variant="danger" loading={moderate.isPending}>{t('admin.reviews.hide')}</Button>
        <Button variant="ghost" onClick={onDone}>{t('common.cancel')}</Button>
      </div>
    </form>
  );
}
