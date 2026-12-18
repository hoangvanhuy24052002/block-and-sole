import { useState } from 'react';
import { useSearchParams } from 'react-router';
import { useForm, useWatch } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { z } from 'zod';
import { useTranslation } from 'react-i18next';
import { Ban, CalendarClock, Clock, Pencil, Plus, Search, Ticket, Trash2 } from 'lucide-react';
import { Badge } from '@/components/ui/Badge';
import { Button, IconButton } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { Checkbox, TextAreaField, TextField } from '@/components/ui/Field';
import { EmptyState, Skeleton } from '@/components/ui/States';
import { toast } from '@/components/ui/toast-store';
import { cn } from '@/lib/cn';
import { AdminPageHeader, FormAlert, LoadError, Pagination, Panel } from '@/features/admin/components';
import { formatDateTime } from '@/features/admin/format';
import { actionErrorMessage } from '@/features/admin/inventory/options';
import {
  useAdminDraw,
  useAdminReleases,
  useChangeReleaseState,
  useDeleteRelease,
  useReleaseColourways,
  useRunDraw,
  useSaveRelease,
} from '@/features/admin/releases/queries';
import type { AdminRelease, ColourwayOption, ReleaseView } from '@/features/admin/releases/types';
import { applyServerErrors } from '@/features/auth/formErrors';
import { ProductImage } from '@/features/catalog/components/ProductImage';
import { ReleaseStatusBadge } from '@/features/releases/ReleasePanel';

const VIEWS: readonly ReleaseView[] = ['upcoming', 'live', 'cancelled', 'all'];

/** "2026-12-20T10:00" in this device's time zone, for a datetime-local input. */
function toLocalInput(iso: string) {
  const d = new Date(iso);
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}`;
}

/**
 * Releases (D81–D86): a release date, purchase limit, members-only switch and Elite window for one colourway.
 * Sales open on the server clock; staff can delay, reschedule or cancel, and customers with a reminder are told.
 */
export function ReleasesAdminPage() {
  const { t } = useTranslation();
  const [params, setParams] = useSearchParams();
  const view = (VIEWS as readonly string[]).includes(params.get('view') ?? '') ? (params.get('view') as ReleaseView) : 'upcoming';
  const q = params.get('q') ?? '';
  const page = Math.max(1, Number(params.get('page')) || 1);
  const releases = useAdminReleases(view, q, page);
  const [search, setSearch] = useState(q);
  const [creating, setCreating] = useState(false);
  const [editing, setEditing] = useState<AdminRelease | null>(null);
  const [changing, setChanging] = useState<{ release: AdminRelease; action: 'delay' | 'cancel' } | null>(null);
  const [deleting, setDeleting] = useState<AdminRelease | null>(null);
  const [drawFor, setDrawFor] = useState<AdminRelease | null>(null);

  const update = (next: Record<string, string | null>) => {
    const p = new URLSearchParams(params);
    for (const [k, v] of Object.entries(next)) {
      if (v === null || v === '') p.delete(k);
      else p.set(k, v);
    }
    setParams(p, { replace: true });
  };

  return (
    <div className="grid gap-6 [&>*]:min-w-0">
      <AdminPageHeader
        title={t('admin.releases.title')}
        description={t('admin.releases.intro')}
        actions={
          <Button icon={<Plus className="size-4" aria-hidden="true" />} onClick={() => setCreating(true)}>
            {t('admin.releases.add')}
          </Button>
        }
      />
      <Panel>
        <div className="flex flex-wrap items-end justify-between gap-4 border-b border-line p-4">
          <div role="group" aria-label={t('admin.releases.viewLabel')} className="flex flex-wrap gap-2">
            {VIEWS.map((v) => (
              <button key={v} type="button" aria-pressed={view === v} onClick={() => update({ view: v === 'upcoming' ? null : v, page: null })}
                className={cn('rounded-control border px-3 py-1.5 text-sm font-semibold',
                  view === v ? 'border-ink bg-ink text-paper' : 'border-line hover:border-ink')}>
                {t(`admin.releases.views.${v}`)}
              </button>
            ))}
          </div>
          <form role="search" className="flex items-end gap-2" onSubmit={(e) => { e.preventDefault(); update({ q: search.trim(), page: null }); }}>
            <TextField label={t('admin.releases.search')} value={search} onChange={(e) => setSearch(e.target.value)} className="w-64" />
            <Button type="submit" variant="secondary" icon={<Search className="size-4" aria-hidden="true" />}>{t('admin.search')}</Button>
          </form>
        </div>
        {releases.isPending ? (
          <div aria-busy="true" className="grid gap-2 p-4">
            {[0, 1, 2].map((n) => <Skeleton key={n} className="h-16 w-full" />)}
          </div>
        ) : releases.isError ? (
          <LoadError error={releases.error} onRetry={() => void releases.refetch()} />
        ) : releases.data.items.length === 0 ? (
          <EmptyState icon={<CalendarClock className="size-8" aria-hidden="true" />} title={t('admin.releases.empty')} />
        ) : (
          <div className="overflow-x-auto" tabIndex={0} role="region" aria-label={t('admin.releases.title')}>
            <table className="w-full min-w-[60rem] text-left text-sm">
              <caption className="sr-only">{t('admin.releases.title')}</caption>
              <thead className="border-b border-line text-steel">
                <tr>
                  <th scope="col" className="px-4 py-3 font-semibold">{t('admin.releases.product')}</th>
                  <th scope="col" className="px-4 py-3 font-semibold">{t('admin.releases.when')}</th>
                  <th scope="col" className="px-4 py-3 font-semibold">{t('admin.releases.rules')}</th>
                  <th scope="col" className="px-4 py-3 text-right font-semibold">{t('admin.releases.reminders')}</th>
                  <th scope="col" className="px-4 py-3 text-right font-semibold">{t('admin.releases.pairs')}</th>
                  <th scope="col" className="px-4 py-3 text-right font-semibold">{t('admin.actions')}</th>
                </tr>
              </thead>
              <tbody>
                {releases.data.items.map((r) => {
                  const name = `${r.productName} · ${r.colourway}`;
                  return (
                    <tr key={r.id} className="border-b border-line last:border-0">
                      <td className="px-4 py-3">
                        <div className="flex items-center gap-3">
                          <div className="size-12 shrink-0 bg-offwhite">{r.image && <ProductImage image={r.image} sizes="3rem" alt="" />}</div>
                          <div>
                            <p className="font-semibold">{r.brand} {r.productName}</p>
                            <p className="text-steel">{r.colourway} · {r.styleCode}</p>
                          </div>
                        </div>
                      </td>
                      <td className="px-4 py-3">
                        <p className="flex flex-wrap items-center gap-2">
                          <ReleaseStatusBadge status={r.status} />
                          {r.method === 'DRAW' && <Badge tone="accent">{t('admin.releases.draw.badge')}</Badge>}
                          <time dateTime={r.releaseAt}>{formatDateTime(r.releaseAt)}</time>
                        </p>
                        {r.method === 'DRAW' && r.drawPhase && (
                          <p className="mt-1 text-steel">{t(`admin.releases.draw.phase.${r.drawPhase}`)}</p>
                        )}
                        {r.note && <p className="mt-1 text-steel">{r.note}</p>}
                      </td>
                      <td className="px-4 py-3">
                        <p>{t('admin.releases.limitShort', { count: r.purchaseLimit })}</p>
                        <p className="text-steel">
                          {r.membersOnly ? t('admin.releases.membersOnly') : t('admin.releases.everyone')}
                          {r.method !== 'DRAW' && r.effectiveEarlyMinutes > 0 && ` · ${t('admin.releases.eliteShort', { count: r.effectiveEarlyMinutes })}`}
                        </p>
                      </td>
                      <td className="px-4 py-3 text-right tabular-nums">{r.reminders}</td>
                      <td className="px-4 py-3 text-right tabular-nums">{r.pairsOrdered}</td>
                      <td className="px-4 py-3">
                        <div className="flex justify-end gap-1">
                          {r.method === 'DRAW' && (
                            <IconButton label={t('admin.releases.draw.openNamed', { name })} onClick={() => setDrawFor(r)}>
                              <Ticket className="size-4" aria-hidden="true" />
                            </IconButton>
                          )}
                          {r.state !== 'CANCELLED' && (
                            <IconButton label={t('admin.editNamed', { name })} onClick={() => setEditing(r)}>
                              <Pencil className="size-4" aria-hidden="true" />
                            </IconButton>
                          )}
                          {r.state === 'SCHEDULED' && !r.opened && (
                            <IconButton label={t('admin.releases.delayNamed', { name })} onClick={() => setChanging({ release: r, action: 'delay' })}>
                              <Clock className="size-4" aria-hidden="true" />
                            </IconButton>
                          )}
                          {r.state !== 'CANCELLED' && (
                            <IconButton label={t('admin.releases.cancelNamed', { name })} onClick={() => setChanging({ release: r, action: 'cancel' })}>
                              <Ban className="size-4" aria-hidden="true" />
                            </IconButton>
                          )}
                          {r.pairsOrdered === 0 && (
                            <IconButton label={t('admin.deleteNamed', { name })} onClick={() => setDeleting(r)}>
                              <Trash2 className="size-4" aria-hidden="true" />
                            </IconButton>
                          )}
                        </div>
                      </td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          </div>
        )}
        {releases.data && (
          <div className="px-4 pb-4">
            <Pagination page={page} pageSize={releases.data.pageSize} total={releases.data.total} onPage={(n) => update({ page: String(n) })} />
          </div>
        )}
      </Panel>

      <Dialog open={creating} onClose={() => setCreating(false)} title={t('admin.releases.addTitle')}>
        {creating && <CreateRelease onDone={() => setCreating(false)} />}
      </Dialog>
      <Dialog open={editing !== null} onClose={() => setEditing(null)}
        title={t('admin.releases.editTitle', { name: editing ? `${editing.productName} · ${editing.colourway}` : '' })}>
        {editing && <ReleaseForm release={editing} onDone={() => setEditing(null)} />}
      </Dialog>
      <ChangeState change={changing} onClose={() => setChanging(null)} />
      <DeleteRelease release={deleting} onClose={() => setDeleting(null)} />
      <Dialog open={drawFor !== null} onClose={() => setDrawFor(null)} variant="drawer"
        title={t('admin.releases.draw.title', { name: drawFor ? `${drawFor.productName} · ${drawFor.colourway}` : '' })}
        description={t('admin.releases.draw.intro')}>
        {drawFor && <DrawResults release={drawFor} />}
      </Dialog>
    </div>
  );
}

/** Pick a colourway (no release yet), then set the release. */
function CreateRelease({ onDone }: { onDone: () => void }) {
  const { t } = useTranslation();
  const [query, setQuery] = useState('');
  const [submitted, setSubmitted] = useState('');
  const [picked, setPicked] = useState<ColourwayOption | null>(null);
  const options = useReleaseColourways(submitted, picked === null);

  if (picked) {
    return (
      <div className="grid gap-4">
        <div className="flex items-center gap-3 rounded-control border border-line p-3">
          <div className="size-12 shrink-0 bg-offwhite">{picked.image && <ProductImage image={picked.image} sizes="3rem" alt="" />}</div>
          <div className="min-w-0 flex-1">
            <p className="font-semibold">{picked.brand} {picked.productName}</p>
            <p className="text-sm text-steel">{picked.colourway} · {picked.styleCode}</p>
          </div>
          <Button variant="ghost" size="sm" onClick={() => setPicked(null)}>{t('admin.releases.change')}</Button>
        </div>
        <ReleaseForm colourway={picked} onDone={onDone} />
      </div>
    );
  }
  return (
    <div className="grid gap-4">
      <form role="search" className="flex items-end gap-2" onSubmit={(e) => { e.preventDefault(); setSubmitted(query.trim()); }}>
        <TextField label={t('admin.releases.findColourway')} hint={t('admin.releases.findHint')} value={query}
          onChange={(e) => setQuery(e.target.value)} className="flex-1" />
        <Button type="submit" variant="secondary">{t('admin.search')}</Button>
      </form>
      {options.isPending ? (
        <Skeleton className="h-24 w-full" />
      ) : options.isError ? (
        <LoadError error={options.error} onRetry={() => void options.refetch()} />
      ) : options.data.length === 0 ? (
        <p className="text-sm text-steel">{t('admin.releases.noColourways')}</p>
      ) : (
        <ul className="grid max-h-80 gap-2 overflow-y-auto" aria-label={t('admin.releases.colourways')}>
          {options.data.map((o) => (
            <li key={o.colourwayId}>
              <button type="button" onClick={() => setPicked(o)}
                className="flex w-full items-center gap-3 rounded-control border border-line p-2 text-left hover:border-ink">
                <span className="size-10 shrink-0 bg-offwhite">{o.image && <ProductImage image={o.image} sizes="2.5rem" alt="" />}</span>
                <span className="min-w-0 flex-1">
                  <span className="block text-sm font-semibold">{o.brand} {o.productName}</span>
                  <span className="block text-xs text-steel">{o.colourway} · {o.styleCode} · {t(`admin.productStatus.${o.productStatus as 'DRAFT'}`)}</span>
                </span>
              </button>
            </li>
          ))}
        </ul>
      )}
    </div>
  );
}

function ReleaseForm({ release, colourway, onDone }: { release?: AdminRelease; colourway?: ColourwayOption; onDone: () => void }) {
  const { t } = useTranslation();
  const save = useSaveRelease();
  const [formError, setFormError] = useState<string | null>(null);
  const locked = release?.opened ?? false;
  const schema = z.object({
    releaseAt: z.string().min(1, t('auth.required')),
    purchaseLimit: z.string().regex(/^(10|[1-9])$/, t('admin.releases.limitInvalid')),
    membersOnly: z.boolean(),
    earlyMinutes: z.string().trim().regex(/^$|^\d{1,4}$/, t('admin.releases.earlyInvalid'))
      .refine((v) => v === '' || Number(v) <= 1440, t('admin.releases.earlyInvalid')),
    method: z.enum(['FIRST_COME', 'DRAW']),
    entryOpensAt: z.string(),
  }).refine((v) => v.method !== 'DRAW' || v.entryOpensAt !== '', { path: ['entryOpensAt'], message: t('auth.required') });
  type Values = z.infer<typeof schema>;
  const { register, handleSubmit, formState, setError, control } = useForm<Values>({
    resolver: zodResolver(schema),
    defaultValues: {
      releaseAt: release ? toLocalInput(release.releaseAt) : '',
      purchaseLimit: String(release?.purchaseLimit ?? 1),
      membersOnly: release?.membersOnly ?? true,
      earlyMinutes: release?.earlyMinutes === undefined ? '' : String(release.earlyMinutes),
      method: release?.method ?? 'FIRST_COME',
      entryOpensAt: release?.entryOpensAt ? toLocalInput(release.entryOpensAt) : '',
    },
  });
  const method = useWatch({ control, name: 'method' });
  const e = formState.errors;
  const onSubmit = handleSubmit(async (values) => {
    setFormError(null);
    const input = {
      releaseAt: new Date(values.releaseAt).toISOString(),
      purchaseLimit: Number(values.purchaseLimit),
      membersOnly: values.membersOnly,
      earlyMinutes: values.method === 'DRAW' || values.earlyMinutes === '' ? null : Number(values.earlyMinutes),
      method: values.method,
      entryOpensAt: values.method === 'DRAW' ? new Date(values.entryOpensAt).toISOString() : null,
    };
    try {
      if (release) await save.mutateAsync({ id: release.id, version: release.version, input });
      else if (colourway) await save.mutateAsync({ styleCode: colourway.styleCode, input });
      toast.success(t('admin.releases.saved'));
      onDone();
    } catch (error) {
      const message = applyServerErrors(t, error, setError, ['releaseAt', 'purchaseLimit', 'earlyMinutes', 'method', 'entryOpensAt']);
      setFormError(message === null ? null : actionErrorMessage(t, error));
    }
  });
  const zone = Intl.DateTimeFormat().resolvedOptions().timeZone;
  return (
    <form noValidate onSubmit={onSubmit} className="grid gap-4">
      <FormAlert message={formError} />
      {release?.state === 'DELAYED' && <p className="text-sm">{t('admin.releases.rescheduleHint')}</p>}
      <fieldset disabled={locked} className="grid gap-2">
        <legend className="mb-1 text-sm font-semibold">{t('admin.releases.draw.method')}</legend>
        {(['FIRST_COME', 'DRAW'] as const).map((m) => (
          <label key={m} className="flex items-start gap-2 text-sm">
            <input type="radio" value={m} className="mt-1 accent-ink" {...register('method')} />
            <span>
              <span className="block font-semibold">{t(`admin.releases.draw.methods.${m}`)}</span>
              <span className="block text-steel">{t(`admin.releases.draw.methodHints.${m}`)}</span>
            </span>
          </label>
        ))}
        {e.method?.message && <p className="text-sm font-semibold text-brick">{e.method.message}</p>}
      </fieldset>
      {method === 'DRAW' && (
        <TextField type="datetime-local" label={t('admin.releases.draw.entryOpensAt')} required disabled={locked}
          hint={t('admin.releases.draw.entryOpensHint')} error={e.entryOpensAt?.message} {...register('entryOpensAt')} />
      )}
      <TextField type="datetime-local" label={t(method === 'DRAW' ? 'admin.releases.draw.drawAt' : 'admin.releases.releaseAt')} required disabled={locked}
        hint={locked ? t('admin.releases.timeLocked') : t('admin.releases.zoneHint', { zone })}
        error={e.releaseAt?.message} {...register('releaseAt')} />
      <div className="grid gap-4 sm:grid-cols-2">
        <TextField label={t('admin.releases.purchaseLimit')} hint={t('admin.releases.purchaseLimitHint')} inputMode="numeric" required
          error={e.purchaseLimit?.message} {...register('purchaseLimit')} />
        {method !== 'DRAW' && (
          <TextField label={t('admin.releases.earlyMinutes')} hint={t('admin.releases.earlyHint')} inputMode="numeric"
            error={e.earlyMinutes?.message} {...register('earlyMinutes')} />
        )}
      </div>
      <Checkbox label={t('admin.releases.membersOnlyLabel')} {...register('membersOnly')} />
      <div className="flex justify-end gap-3">
        <Button variant="ghost" onClick={onDone}>{t('common.cancel')}</Button>
        <Button type="submit" loading={save.isPending}>{t('admin.save')}</Button>
      </div>
    </form>
  );
}

function ChangeState({ change, onClose }: { change: { release: AdminRelease; action: 'delay' | 'cancel' } | null; onClose: () => void }) {
  const { t } = useTranslation();
  const mutation = useChangeReleaseState();
  const [note, setNote] = useState('');
  const [error, setError] = useState<string | null>(null);
  const close = () => { setNote(''); setError(null); onClose(); };
  const name = change ? `${change.release.productName} · ${change.release.colourway}` : '';
  const action = change?.action ?? 'delay';
  return (
    <Dialog open={change !== null} onClose={close}
      title={t(action === 'delay' ? 'admin.releases.delayTitle' : 'admin.releases.cancelTitle', { name })}
      description={t(action === 'delay' ? 'admin.releases.delayBody' : 'admin.releases.cancelBody', { count: change?.release.reminders ?? 0 })}
      footer={
        <div className="flex justify-end gap-3">
          <Button variant="ghost" onClick={close}>{t('common.cancel')}</Button>
          <Button variant={action === 'cancel' ? 'danger' : 'primary'} loading={mutation.isPending} onClick={() => {
            if (!change) return;
            mutation.mutate({ ...change, note: note.trim() }, {
              onSuccess: () => { toast.success(t(action === 'delay' ? 'admin.releases.delayed' : 'admin.releases.cancelled')); close(); },
              onError: (err) => setError(actionErrorMessage(t, err)),
            });
          }}>
            {t(action === 'delay' ? 'admin.releases.delay' : 'admin.releases.cancelRelease')}
          </Button>
        </div>
      }>
      <div className="grid gap-4">
        <FormAlert message={error} />
        <TextAreaField label={t('admin.releases.note')} hint={t('admin.releases.noteHint')} rows={3} maxLength={300}
          value={note} onChange={(e) => setNote(e.target.value)} />
      </div>
    </Dialog>
  );
}

function DeleteRelease({ release, onClose }: { release: AdminRelease | null; onClose: () => void }) {
  const { t } = useTranslation();
  const remove = useDeleteRelease();
  const [error, setError] = useState<string | null>(null);
  return (
    <Dialog open={release !== null} onClose={() => { setError(null); onClose(); }}
      title={t('admin.releases.deleteTitle', { name: release ? `${release.productName} · ${release.colourway}` : '' })}
      description={t('admin.releases.deleteBody')}
      footer={
        <div className="flex justify-end gap-3">
          <Button variant="ghost" onClick={onClose}>{t('common.cancel')}</Button>
          <Button variant="danger" loading={remove.isPending} onClick={() => {
            if (!release) return;
            remove.mutate(release, {
              onSuccess: () => { toast.success(t('admin.releases.deleted')); setError(null); onClose(); },
              onError: (err) => setError(actionErrorMessage(t, err)),
            });
          }}>
            {t('admin.delete')}
          </Button>
        </div>
      }>
      <FormAlert message={error} />
    </Dialog>
  );
}

/** A draw's results per size and its audit trail; "Run draw" once entries close. Nobody can pick a winner. */
function DrawResults({ release }: { release: AdminRelease }) {
  const { t } = useTranslation();
  const draw = useAdminDraw(release.id);
  const run = useRunDraw();
  const [error, setError] = useState<string | null>(null);
  if (draw.isPending) return <Skeleton className="h-40 w-full" />;
  if (draw.isError) return <LoadError error={draw.error} onRetry={() => void draw.refetch()} />;
  const d = draw.data;
  const sizes = d.sizes.filter((s) => s.entries > 0 || s.available > 0);
  return (
    <div className="grid gap-5">
      <FormAlert message={error} />
      <dl className="grid grid-cols-2 gap-3 text-sm">
        <div><dt className="text-steel">{t('admin.releases.draw.phaseLabel')}</dt><dd className="font-semibold">{t(`admin.releases.draw.phase.${d.phase}`)}</dd></div>
        <div><dt className="text-steel">{t('admin.releases.draw.entries')}</dt><dd className="font-semibold tabular-nums">{d.entries}</dd></div>
        <div><dt className="text-steel">{t('admin.releases.draw.entryOpensAt')}</dt><dd><time dateTime={d.entryOpensAt}>{formatDateTime(d.entryOpensAt)}</time></dd></div>
        <div><dt className="text-steel">{t('admin.releases.draw.drawAt')}</dt><dd><time dateTime={d.closesAt}>{formatDateTime(d.closesAt)}</time></dd></div>
        {d.drawnAt && (
          <div className="col-span-2"><dt className="text-steel">{t('admin.releases.draw.drawn')}</dt>
            <dd><time dateTime={d.drawnAt}>{formatDateTime(d.drawnAt)}</time> · {d.drawnBy ?? t('admin.releases.draw.byJob')}</dd></div>
        )}
      </dl>
      {d.phase === 'DRAWING' && (
        <div className="grid gap-2 border border-ink p-3">
          <p className="text-sm">{t('admin.releases.draw.runHint')}</p>
          <Button className="justify-self-start" loading={run.isPending} onClick={() => {
            setError(null);
            run.mutate(release.id, {
              onSuccess: (r) => {
                toast.success(r.ran ? t('admin.releases.draw.ran', { winners: r.winners, waitlisted: r.waitlisted })
                  : t('admin.releases.draw.alreadyRan'));
                void draw.refetch();
              },
              onError: (err) => setError(actionErrorMessage(t, err)),
            });
          }}>
            {t('admin.releases.draw.run')}
          </Button>
        </div>
      )}
      <div className="overflow-x-auto" tabIndex={0} role="region" aria-label={t('admin.releases.draw.bySize')}>
        <table className="w-full min-w-[32rem] text-left text-sm">
          <caption className="mb-2 text-left font-semibold">{t('admin.releases.draw.bySize')}</caption>
          <thead className="border-b border-line text-steel">
            <tr>
              <th scope="col" className="py-2 pr-3 font-semibold">{t('admin.releases.draw.size')}</th>
              {(['entries', 'available', 'won', 'purchased', 'waitlist', 'expired'] as const).map((k) => (
                <th key={k} scope="col" className="py-2 pr-3 text-right font-semibold">{t(`admin.releases.draw.cols.${k}`)}</th>
              ))}
            </tr>
          </thead>
          <tbody>
            {sizes.length === 0 ? (
              <tr><td colSpan={7} className="py-3 text-steel">{t('admin.releases.draw.noEntries')}</td></tr>
            ) : sizes.map((s) => (
              <tr key={s.sku} className="border-b border-line last:border-0">
                <th scope="row" className="py-2 pr-3 font-semibold">{s.size}</th>
                <td className="py-2 pr-3 text-right tabular-nums">{s.entries}</td>
                <td className="py-2 pr-3 text-right tabular-nums">{s.available}</td>
                <td className="py-2 pr-3 text-right tabular-nums">{s.won + s.offered}</td>
                <td className="py-2 pr-3 text-right tabular-nums">{s.purchased}</td>
                <td className="py-2 pr-3 text-right tabular-nums">{s.waitlist}</td>
                <td className="py-2 pr-3 text-right tabular-nums">{s.expired}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      <section aria-labelledby="draw-trail" className="grid gap-2">
        <h3 id="draw-trail" className="font-semibold">{t('admin.releases.draw.trail')}</h3>
        <p className="text-sm text-steel">{t('admin.releases.draw.trailHint')}</p>
        {d.events.length === 0 ? (
          <p className="text-sm text-steel">{t('admin.releases.draw.noEvents')}</p>
        ) : (
          <ol className="grid max-h-96 gap-1 overflow-y-auto text-sm" tabIndex={0} aria-label={t('admin.releases.draw.trail')}>
            {d.events.map((ev) => (
              <li key={ev.id} className="grid grid-cols-[9rem_1fr] gap-2 border-b border-line py-1.5 last:border-0">
                <time dateTime={ev.at} className="text-steel">{formatDateTime(ev.at)}</time>
                <span>
                  <span className="font-semibold">{t(`admin.releases.draw.events.${ev.event}`)}</span>
                  {ev.entrant && ` · ${ev.entrant}`}
                  {ev.detail && <span className="text-steel"> · {ev.detail}</span>}
                  {ev.actor && <span className="text-steel"> · {ev.actor}</span>}
                </span>
              </li>
            ))}
          </ol>
        )}
      </section>
    </div>
  );
}
