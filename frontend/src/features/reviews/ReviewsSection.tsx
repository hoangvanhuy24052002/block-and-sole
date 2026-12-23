import { useEffect, useId, useState } from 'react';
import { Link, useLocation } from 'react-router';
import { useTranslation } from 'react-i18next';
import { Award, Camera, Flag, ShieldCheck, ThumbsUp, Trash2, X } from 'lucide-react';
import { Badge } from '@/components/ui/Badge';
import { Button, IconButton } from '@/components/ui/Button';
import { buttonClasses } from '@/components/ui/buttonStyles';
import { Dialog } from '@/components/ui/Dialog';
import { SelectField, TextAreaField, TextField } from '@/components/ui/Field';
import { ErrorState, Skeleton } from '@/components/ui/States';
import { toast } from '@/components/ui/toast-store';
import { ApiError } from '@/lib/api';
import { cn } from '@/lib/cn';
import { formatDecimal } from '@/features/catalog/format';
import { errorMessage } from '@/features/auth/formErrors';
import { useSession } from '@/features/auth/queries';
import { formatDate } from '@/features/orders/format';
import { useDeleteReview, useHelpful, useReportReview, useReviews, useSaveReview } from './queries';
import { Stars } from './Stars';
import type { Fit, MyReview, ReportReason, Review, ReviewFilters, ReviewInput, ReviewSort, ReviewSummary } from './types';

const MAX_PHOTOS = 4;
const ACCEPT = 'image/jpeg,image/png,image/webp';

/**
 * Reviews on the product page (spec section 13): rating summary and distribution, fit, sorting and filters,
 * helpful votes and reports. Signed-in customers with a confirmed email write, edit and delete their own.
 */
export function ReviewsSection({ slug, productName }: { slug: string; productName: string }) {
  const { t } = useTranslation();
  const location = useLocation();
  const session = useSession();
  const [filters, setFilters] = useState<ReviewFilters>({ sort: 'newest', photos: false, page: 1 });
  const reviews = useReviews(slug, filters);
  const [editing, setEditing] = useState<MyReview | 'new' | null>(null);
  const user = session.data?.user;
  const canWritePermission = user?.permissions.includes('review.write') ?? false;

  useEffect(() => {
    if (location.hash === '#reviews') document.getElementById('reviews')?.scrollIntoView();
  }, [location.hash, reviews.isSuccess]);

  const set = (next: Partial<ReviewFilters>) => setFilters((f) => ({ ...f, page: 1, ...next }));

  return (
    <section id="reviews" aria-labelledby="reviews-heading" className="mx-auto max-w-[90rem] scroll-mt-32 px-4 py-12 sm:px-8">
      <h2 id="reviews-heading" className="font-wide text-2xl md:text-3xl">{t('reviews.title')}</h2>
      {reviews.isPending ? (
        <div aria-busy="true" className="mt-6 grid gap-6 lg:grid-cols-[20rem_1fr]"><Skeleton className="h-48" /><Skeleton className="h-48" /></div>
      ) : reviews.isError ? (
        <ErrorState className="mt-6" title={t('errors.loadFailed')} body={errorMessage(t, reviews.error)} onRetry={() => void reviews.refetch()} />
      ) : (
        <div className="mt-6 grid items-start gap-10 lg:grid-cols-[20rem_1fr]">
          <div className="flex flex-col gap-6">
            <SummaryPanel summary={reviews.data.summary} active={filters.rating}
              onPick={(stars) => set({ rating: filters.rating === stars ? undefined : stars })} />
            {reviews.data.myReview ? (
              <div className="flex flex-col gap-2 rounded-card border border-line p-4 text-sm">
                <p className="font-semibold">{t('reviews.yours')}</p>
                {reviews.data.myReview.status === 'HIDDEN' && (
                  <p className="text-brick">{t('reviews.hiddenReason', { reason: reviews.data.myReview.hiddenReason })}</p>
                )}
                <Button variant="secondary" onClick={() => setEditing(reviews.data.myReview ?? null)}>{t('reviews.edit')}</Button>
              </div>
            ) : reviews.data.canWrite && canWritePermission ? (
              <Button size="lg" onClick={() => setEditing('new')}>{t('reviews.write')}</Button>
            ) : !user ? (
              <p className="text-sm">
                <Link to={`/sign-in?next=${encodeURIComponent(`/products/${slug}#reviews`)}`} className="font-semibold underline underline-offset-4">
                  {t('reviews.signIn')}
                </Link>{' '}{t('reviews.signInToWrite')}
              </p>
            ) : !user.emailVerified ? (
              <p className="text-sm text-steel">{t('reviews.verifyFirst')}</p>
            ) : null}
          </div>

          <div className="flex flex-col gap-4">
            <div className="flex flex-wrap items-end gap-4">
              <SelectField label={t('reviews.sort')} value={filters.sort} className="sm:w-56"
                onChange={(e) => set({ sort: e.target.value as ReviewSort })}
                options={(['newest', 'helpful', 'highest', 'lowest'] as const).map((s) => ({ value: s, label: t(`reviews.sorts.${s}`) }))} />
              <label className="flex h-11 items-center gap-2 text-sm font-semibold">
                <input type="checkbox" className="size-4 accent-ink" checked={filters.photos} onChange={(e) => set({ photos: e.target.checked })} />
                {t('reviews.withPhotos')}
              </label>
              {filters.rating && (
                <button type="button" onClick={() => set({ rating: undefined })}
                  className="inline-flex h-9 items-center gap-1 rounded-control border border-ink px-3 text-sm font-semibold">
                  {t('reviews.starFilter', { count: filters.rating })}
                  <X aria-hidden="true" className="size-4" /><span className="sr-only">{t('reviews.clearFilter')}</span>
                </button>
              )}
            </div>
            <p role="status" className="text-sm text-steel">{t('reviews.showing', { count: reviews.data.total })}</p>
            {reviews.data.items.length === 0 ? (
              <p className="rounded-card border border-line p-6 text-sm text-steel">
                {reviews.data.summary.count === 0 ? t('reviews.none') : t('reviews.noneMatch')}
              </p>
            ) : (
              <ul className="flex flex-col divide-y divide-line border-y border-line">
                {reviews.data.items.map((r) => (
                  <ReviewItem key={r.id} review={r} slug={slug} signedIn={canWritePermission}
                    onEdit={() => reviews.data.myReview && setEditing(reviews.data.myReview)} />
                ))}
              </ul>
            )}
            {reviews.data.total > reviews.data.page * reviews.data.pageSize && (
              <Button variant="secondary" className="self-start" loading={reviews.isFetching}
                onClick={() => setFilters((f) => ({ ...f, page: f.page + 1 }))}>
                {t('reviews.more')}
              </Button>
            )}
            {filters.page > 1 && (
              <Button variant="ghost" className="self-start" onClick={() => setFilters((f) => ({ ...f, page: 1 }))}>
                {t('reviews.backToFirst')}
              </Button>
            )}
          </div>
        </div>
      )}
      {editing && (
        <ReviewFormDialog slug={slug} productName={productName} review={editing === 'new' ? null : editing}
          onClose={() => setEditing(null)} />
      )}
    </section>
  );
}

function SummaryPanel({ summary, active, onPick }: { summary: ReviewSummary; active?: number; onPick: (stars: number) => void }) {
  const { t } = useTranslation();
  const fitTotal = summary.fit.small + summary.fit.trueToSize + summary.fit.large;
  return (
    <div className="flex flex-col gap-4">
      <div className="flex items-end gap-3">
        <span className="font-wide text-5xl leading-none">{summary.count === 0 ? '–' : formatDecimal(summary.average)}</span>
        <div className="flex flex-col gap-1">
          <Stars value={summary.average} size="lg" />
          <span className="text-sm text-steel">{t('reviews.count', { count: summary.count })}</span>
        </div>
      </div>
      <ul className="flex flex-col gap-1.5" aria-label={t('reviews.distribution')}>
        {summary.distribution.map((d) => {
          const share = summary.count === 0 ? 0 : Math.round((d.count / summary.count) * 100);
          return (
            <li key={d.stars}>
              <button type="button" disabled={d.count === 0} aria-pressed={active === d.stars} onClick={() => onPick(d.stars)}
                className={cn('flex w-full items-center gap-3 rounded-control px-1 py-1 text-sm enabled:hover:bg-offwhite disabled:text-steel',
                  active === d.stars && 'bg-offwhite font-semibold')}>
                <span className="w-14 shrink-0 text-left">{t('reviews.starCount', { count: d.stars })}</span>
                <span className="h-2 flex-1 overflow-hidden rounded-full bg-line" aria-hidden="true">
                  <span className="block h-full bg-ink" style={{ width: `${share}%` }} />
                </span>
                <span className="w-8 shrink-0 text-right">{d.count}</span>
                <span className="sr-only">{t('reviews.filterBy', { count: d.stars })}</span>
              </button>
            </li>
          );
        })}
      </ul>
      {fitTotal > 0 && (
        <div className="text-sm">
          <p className="font-semibold">{t('reviews.fitTitle')}</p>
          <dl className="mt-2 grid grid-cols-3 gap-1 text-center">
            {([['SMALL', summary.fit.small], ['TRUE', summary.fit.trueToSize], ['LARGE', summary.fit.large]] as const).map(([k, n]) => (
              <div key={k} className="rounded-control border border-line p-2">
                <dt className="text-xs text-steel">{t(`reviews.fit.${k}`)}</dt>
                <dd className="font-semibold">{Math.round((n / fitTotal) * 100)}%</dd>
              </div>
            ))}
          </dl>
        </div>
      )}
    </div>
  );
}

function ReviewItem({ review: r, slug, signedIn, onEdit }: { review: Review; slug: string; signedIn: boolean; onEdit: () => void }) {
  const { t } = useTranslation();
  const helpful = useHelpful(slug);
  const [reporting, setReporting] = useState(false);
  const [photo, setPhoto] = useState<string | null>(null);
  return (
    <li className="flex flex-col gap-2 py-5">
      <div className="flex flex-wrap items-center gap-x-3 gap-y-1">
        <Stars value={r.rating} />
        <span className="text-sm font-semibold">{r.author}</span>
        <span className="text-sm text-steel"><time dateTime={r.createdAt}>{formatDate(r.createdAt)}</time>{r.edited ? ` · ${t('reviews.edited')}` : ''}</span>
        {r.verifiedPurchase && (
          <span className="inline-flex items-center gap-1 text-xs font-bold uppercase tracking-wider text-moss">
            <ShieldCheck aria-hidden="true" className="size-4" />{t('reviews.verified')}
          </span>
        )}
        {r.rewarded && (
          <span className="inline-flex items-center gap-1 text-xs font-bold uppercase tracking-wider text-steel">
            <Award aria-hidden="true" className="size-4" />{t('reviews.rewarded')}
          </span>
        )}
        {r.demo && <Badge>{t('reviews.demo')}</Badge>}
      </div>
      <h3 className="font-semibold">{r.title}</h3>
      <p className="whitespace-pre-line text-sm leading-6">{r.body}</p>
      {(r.fit || r.size) && (
        <p className="text-sm text-steel">
          {r.size ? t('reviews.boughtSize', { size: r.size }) : ''}{r.size && r.fit ? ' · ' : ''}{r.fit ? t(`reviews.fit.${r.fit}`) : ''}
        </p>
      )}
      {r.photos.length > 0 && (
        <ul className="flex flex-wrap gap-2" aria-label={t('reviews.photos')}>
          {r.photos.map((p, i) => (
            <li key={p.id}>
              <button type="button" onClick={() => setPhoto(p.url)} className="block size-20 overflow-hidden rounded-control border border-line">
                <img src={p.url} srcSet={p.srcSet} sizes="80px" width={p.width} height={p.height} loading="lazy"
                  alt={t('reviews.photoAlt', { n: i + 1, author: r.author })} className="size-full object-cover" />
              </button>
            </li>
          ))}
        </ul>
      )}
      <div className="flex flex-wrap items-center gap-3 text-sm">
        {r.mine ? (
          <Button variant="ghost" size="sm" onClick={onEdit}>{t('reviews.edit')}</Button>
        ) : signedIn ? (
          <>
            <button type="button" aria-pressed={r.votedHelpful} disabled={helpful.isPending}
              onClick={() => helpful.mutate({ id: r.id, helpful: !r.votedHelpful }, { onError: (e) => toast.error(errorMessage(t, e)) })}
              className={cn('inline-flex h-9 items-center gap-1.5 rounded-control border px-3 font-semibold',
                r.votedHelpful ? 'border-ink bg-ink text-paper' : 'border-line hover:border-ink')}>
              <ThumbsUp aria-hidden="true" className="size-4" />{t('reviews.helpful', { count: r.helpfulCount })}
            </button>
            <button type="button" onClick={() => setReporting(true)} className="inline-flex items-center gap-1 text-steel underline-offset-4 hover:underline">
              <Flag aria-hidden="true" className="size-4" />{t('reviews.report')}
            </button>
          </>
        ) : (
          r.helpfulCount > 0 && <span className="text-steel">{t('reviews.foundHelpful', { count: r.helpfulCount })}</span>
        )}
      </div>
      {reporting && <ReportDialog reviewId={r.id} onClose={() => setReporting(false)} />}
      {photo && (
        <Dialog open onClose={() => setPhoto(null)} title={t('reviews.photoBy', { author: r.author })}>
          <img src={photo} alt={t('reviews.photoBy', { author: r.author })} className="max-h-[70vh] w-full object-contain" />
        </Dialog>
      )}
    </li>
  );
}

function ReportDialog({ reviewId, onClose }: { reviewId: number; onClose: () => void }) {
  const { t } = useTranslation();
  const report = useReportReview();
  const [reason, setReason] = useState<ReportReason>('SPAM');
  const [note, setNote] = useState('');
  const submit = () => report.mutate({ id: reviewId, reason, note: note.trim() || undefined }, {
    onSuccess: () => {
      toast.success(t('reviews.reported'));
      onClose();
    },
    onError: (e) => toast.error(errorMessage(t, e)),
  });
  return (
    <Dialog open onClose={onClose} title={t('reviews.reportTitle')} description={t('reviews.reportHelp')}
      footer={
        <div className="flex w-full flex-col-reverse gap-2 sm:flex-row sm:justify-end">
          <Button variant="secondary" onClick={onClose}>{t('common.cancel')}</Button>
          <Button onClick={submit} loading={report.isPending}>{t('reviews.sendReport')}</Button>
        </div>
      }>
      <div className="flex flex-col gap-4">
        <SelectField label={t('reviews.reportReason')} value={reason} onChange={(e) => setReason(e.target.value as ReportReason)}
          options={(['SPAM', 'OFFENSIVE', 'OFF_TOPIC', 'PERSONAL_INFO', 'OTHER'] as const).map((r) => ({ value: r, label: t(`reviews.reasons.${r}`) }))} />
        <TextAreaField label={t('reviews.reportNote')} maxLength={500} value={note} onChange={(e) => setNote(e.target.value)} />
      </div>
    </Dialog>
  );
}

function ReviewFormDialog({ slug, productName, review, onClose }: {
  slug: string; productName: string; review: MyReview | null; onClose: () => void;
}) {
  const { t } = useTranslation();
  const save = useSaveReview(slug);
  const remove = useDeleteReview(slug);
  const ratingName = useId();
  const [rating, setRating] = useState(review?.rating ?? 0);
  const [title, setTitle] = useState(review?.title ?? '');
  const [body, setBody] = useState(review?.body ?? '');
  const [fit, setFit] = useState<Fit | ''>(review?.fit ?? '');
  const [size, setSize] = useState(review?.size ?? '');
  const [keep, setKeep] = useState(review?.photos ?? []);
  const [files, setFiles] = useState<Array<{ file: File; url: string }>>([]);
  const [errors, setErrors] = useState<Record<string, string>>({});
  const [confirmDelete, setConfirmDelete] = useState(false);
  const removeFile = (url: string) => {
    URL.revokeObjectURL(url);
    setFiles(files.filter((f) => f.url !== url));
  };

  const submit = () => {
    const next: Record<string, string> = {};
    if (rating < 1) next.rating = t('reviews.form.ratingRequired');
    if (!title.trim()) next.title = t('auth.required');
    if (body.trim().length < 10) next.body = t('reviews.form.bodyShort');
    setErrors(next);
    if (Object.keys(next).length > 0) return;
    const input: ReviewInput = { rating, title: title.trim(), body: body.trim(), fit: fit || undefined, size: size.trim() || undefined };
    const removed = (review?.photos ?? []).filter((p) => !keep.some((k) => k.id === p.id)).map((p) => p.id);
    save.mutate({ id: review?.id, input, add: files.map((f) => f.file), remove: removed }, {
      onSuccess: ({ failed }) => {
        if (failed.length > 0) toast.error(t('reviews.form.photoFailed', { detail: failed.join('; ') }));
        else toast.success(review ? t('reviews.form.updated') : t('reviews.form.posted'));
        onClose();
      },
      onError: (e) => {
        if (e instanceof ApiError && e.fieldErrors.length > 0) {
          setErrors(Object.fromEntries(e.fieldErrors.map((f) => [f.field, f.message])));
        } else {
          toast.error(errorMessage(t, e));
        }
      },
    });
  };

  const del = () => review && remove.mutate(review.id, {
    onSuccess: () => {
      toast.success(t('reviews.form.deleted'));
      onClose();
    },
    onError: (e) => toast.error(errorMessage(t, e)),
  });

  const room = MAX_PHOTOS - keep.length - files.length;
  return (
    <Dialog open onClose={onClose} title={review ? t('reviews.form.editTitle') : t('reviews.form.title')} description={productName}
      footer={
        <div className="flex w-full flex-col-reverse gap-2 sm:flex-row sm:items-center sm:justify-between">
          {review ? (
            confirmDelete ? (
              <div className="flex items-center gap-2 text-sm">
                <span>{t('reviews.form.deleteConfirm')}</span>
                <Button size="sm" onClick={del} loading={remove.isPending}>{t('reviews.form.deleteYes')}</Button>
                <Button size="sm" variant="secondary" onClick={() => setConfirmDelete(false)}>{t('common.cancel')}</Button>
              </div>
            ) : (
              <Button variant="ghost" onClick={() => setConfirmDelete(true)} icon={<Trash2 aria-hidden="true" className="size-4" />}>
                {t('reviews.form.delete')}
              </Button>
            )
          ) : <span />}
          <div className="flex flex-col-reverse gap-2 sm:flex-row">
            <Button variant="secondary" onClick={onClose}>{t('common.cancel')}</Button>
            <Button onClick={submit} loading={save.isPending}>{review ? t('reviews.form.save') : t('reviews.form.post')}</Button>
          </div>
        </div>
      }>
      <div className="flex flex-col gap-5">
        <fieldset aria-describedby={errors.rating ? `${ratingName}-error` : undefined}>
          <legend className="text-sm font-semibold">{t('reviews.form.rating')}<span className="text-brick" aria-hidden="true"> *</span></legend>
          <div className="mt-2 flex gap-1">
            {[1, 2, 3, 4, 5].map((n) => (
              <label key={n} className={cn('flex size-11 cursor-pointer items-center justify-center rounded-control border text-sm font-bold',
                'has-[:focus-visible]:outline-2 has-[:focus-visible]:outline-offset-2',
                n <= rating ? 'border-ink bg-ink text-paper' : 'border-line hover:border-ink')}>
                <input type="radio" name={ratingName} value={n} checked={rating === n} onChange={() => setRating(n)} className="sr-only" />
                <span aria-hidden="true">{n}★</span>
                <span className="sr-only">{t('reviews.starCount', { count: n })}</span>
              </label>
            ))}
          </div>
          {errors.rating && <p id={`${ratingName}-error`} role="alert" className="mt-1.5 text-sm font-medium text-brick">{errors.rating}</p>}
        </fieldset>
        <TextField label={t('reviews.form.headline')} required maxLength={100} value={title} onChange={(e) => setTitle(e.target.value)} error={errors.title} />
        <TextAreaField label={t('reviews.form.body')} required maxLength={5000} value={body} onChange={(e) => setBody(e.target.value)}
          hint={t('reviews.form.bodyHint')} error={errors.body} />
        <div className="grid gap-4 sm:grid-cols-2">
          <SelectField label={t('reviews.form.fit')} value={fit} onChange={(e) => setFit(e.target.value as Fit | '')}
            options={[{ value: '', label: t('reviews.form.fitNone') },
              ...(['SMALL', 'TRUE', 'LARGE'] as const).map((f) => ({ value: f, label: t(`reviews.fit.${f}`) }))]} />
          <TextField label={t('reviews.form.size')} maxLength={20} value={size} onChange={(e) => setSize(e.target.value)} />
        </div>
        <div className="flex flex-col gap-2">
          <p className="text-sm font-semibold">{t('reviews.form.photos')}</p>
          <p className="text-sm text-steel">{t('reviews.form.photosHint', { max: MAX_PHOTOS })}</p>
          <ul className="flex flex-wrap gap-2">
            {keep.map((p) => (
              <li key={p.id} className="relative size-20 overflow-hidden rounded-control border border-line">
                <img src={p.url} alt="" className="size-full object-cover" />
                <IconButton label={t('reviews.form.removePhoto')} className="absolute right-0 top-0 bg-paper/90"
                  onClick={() => setKeep(keep.filter((k) => k.id !== p.id))}><X className="size-4" /></IconButton>
              </li>
            ))}
            {files.map((p) => (
              <li key={p.url} className="relative size-20 overflow-hidden rounded-control border border-line">
                <img src={p.url} alt="" className="size-full object-cover" />
                <IconButton label={t('reviews.form.removePhoto')} className="absolute right-0 top-0 bg-paper/90"
                  onClick={() => removeFile(p.url)}><X className="size-4" /></IconButton>
              </li>
            ))}
          </ul>
          {room > 0 && (
            <label className={cn(buttonClasses('secondary'), 'cursor-pointer self-start has-[:focus-visible]:outline-2')}>
              <Camera aria-hidden="true" className="size-4" />{t('reviews.form.addPhotos')}
              <input type="file" accept={ACCEPT} multiple className="sr-only"
                onChange={(e) => {
                  const picked = Array.from(e.target.files ?? []).slice(0, room);
                  setFiles([...files, ...picked.map((file) => ({ file, url: URL.createObjectURL(file) }))]);
                  e.target.value = '';
                }} />
            </label>
          )}
        </div>
      </div>
    </Dialog>
  );
}
