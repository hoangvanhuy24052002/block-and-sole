import { useMemo, useRef, useState } from 'react';
import { Link, useLocation, useNavigate, useParams, useSearchParams } from 'react-router';
import { useTranslation } from 'react-i18next';
import {
  ArrowDown, ArrowLeft, ArrowUp, Eye, Image as ImageIcon, Mail, MousePointerClick, Plus, Search, Send, ShoppingBag, Trash2, Users,
} from 'lucide-react';
import { Badge, type BadgeTone } from '@/components/ui/Badge';
import { Button } from '@/components/ui/Button';
import { buttonClasses } from '@/components/ui/buttonStyles';
import { Dialog } from '@/components/ui/Dialog';
import { Checkbox, SelectField, TextAreaField, TextField } from '@/components/ui/Field';
import { EmptyState, Skeleton } from '@/components/ui/States';
import { toast } from '@/components/ui/toast-store';
import { cn } from '@/lib/cn';
import { ApiError } from '@/lib/api';
import { PROVINCES } from '@/features/account/types';
import { AdminPageHeader, FormAlert, LoadError, Panel, StatCard } from '@/features/admin/components';
import { formatDateTime } from '@/features/admin/format';
import { actionErrorMessage } from '@/features/admin/inventory/options';
import { useAdminBrands } from '@/features/admin/queries';
import { useMediaLibrary } from '@/features/admin/marketing/queries';
import {
  useAudienceCount, useCampaign, useCampaignAction, useCampaignProducts, useCampaigns, usePickedProducts, usePreview,
} from '@/features/admin/campaigns/queries';
import {
  BLOCK_TYPES, CAMPAIGN_STATUSES, CAMPAIGN_TOPICS, LEVELS,
  type Audience, type Block, type BlockType, type CampaignInput, type CampaignStatus, type CampaignView,
} from '@/features/admin/campaigns/types';
import { storeTimeToIso } from '@/features/admin/campaigns/time';
import type { Topic } from '@/features/marketing/types';

const STATUS_TONE: Record<CampaignStatus, BadgeTone> = {
  DRAFT: 'neutral', SCHEDULED: 'accent', SENDING: 'dark', PAUSED: 'accent', SENT: 'success', CANCELLED: 'neutral',
};
const money = new Intl.NumberFormat('en-CA', { style: 'currency', currency: 'CAD' });
const count = new Intl.NumberFormat('en-CA');

function StatusBadge({ status }: { status: CampaignStatus }) {
  const { t } = useTranslation();
  return <Badge tone={STATUS_TONE[status]}>{t(`admin.campaigns.status.${status}`)}</Badge>;
}

// ------------------------------------------------------------------ list

/** /admin/campaigns: running and scheduled campaigns first. */
export function CampaignsPage() {
  const { t } = useTranslation();
  const [params, setParams] = useSearchParams();
  const status = params.get('status') ?? '';
  const list = useCampaigns(status);
  return (
    <div className="grid gap-6 [&>*]:min-w-0">
      <AdminPageHeader title={t('admin.campaigns.title')} description={t('admin.campaigns.intro')}
        actions={<Link to="/admin/campaigns/new" className={buttonClasses('primary')}><Plus className="size-4" aria-hidden="true" />{t('admin.campaigns.new')}</Link>} />
      <Panel>
        <nav aria-label={t('admin.campaigns.tabs')} className="flex gap-1 overflow-x-auto border-b border-line px-2">
          {(['', ...CAMPAIGN_STATUSES] as const).map((s) => (
            <button key={s || 'all'} type="button" aria-current={status === s ? 'page' : undefined}
              onClick={() => setParams(s ? { status: s } : {})}
              className={cn('whitespace-nowrap border-b-2 px-3 py-3 text-sm font-semibold',
                status === s ? 'border-ink text-ink' : 'border-transparent text-steel hover:text-ink')}>
              {s ? t(`admin.campaigns.status.${s}`) : t('admin.campaigns.all')}
              {s && list.data && <span className="ml-1.5 tabular-nums text-steel">{list.data.counts[s]}</span>}
            </button>
          ))}
        </nav>
        {list.isPending ? (
          <div aria-busy="true" className="grid gap-2 p-4">{[0, 1, 2].map((n) => <Skeleton key={n} className="h-14 w-full" />)}</div>
        ) : list.isError ? (
          <LoadError error={list.error} onRetry={() => void list.refetch()} />
        ) : list.data.items.length === 0 ? (
          <EmptyState icon={<Mail className="size-8" aria-hidden="true" />} title={t('admin.campaigns.empty')} body={t('admin.campaigns.emptyBody')} />
        ) : (
          <div className="overflow-x-auto" tabIndex={0} role="region" aria-label={t('admin.campaigns.title')}>
            <table className="w-full min-w-[48rem] text-left text-sm">
              <caption className="sr-only">{t('admin.campaigns.title')}</caption>
              <thead className="border-b border-line text-steel">
                <tr>
                  <th scope="col" className="px-4 py-3 font-semibold">{t('admin.campaigns.name')}</th>
                  <th scope="col" className="px-3 py-3 font-semibold">{t('admin.campaigns.topic')}</th>
                  <th scope="col" className="px-3 py-3 font-semibold">{t('admin.status')}</th>
                  <th scope="col" className="px-3 py-3 font-semibold">{t('admin.campaigns.when')}</th>
                  <th scope="col" className="px-4 py-3 text-right font-semibold">{t('admin.campaigns.sentOf')}</th>
                </tr>
              </thead>
              <tbody>
                {list.data.items.map((c) => (
                  <tr key={c.id} className="border-b border-line last:border-0">
                    <td className="px-4 py-3">
                      <Link to={`/admin/campaigns/${c.id}`} className="font-semibold underline-offset-4 hover:underline">{c.name}</Link>
                      <p className="text-steel">{c.subject}</p>
                    </td>
                    <td className="px-3 py-3">{t(`marketing.topics.${c.topic}`)}</td>
                    <td className="px-3 py-3"><StatusBadge status={c.status} /></td>
                    <td className="px-3 py-3 text-steel">
                      {formatDateTime(c.startedAt ?? c.scheduledAt ?? c.updatedAt)}
                    </td>
                    <td className="px-4 py-3 text-right tabular-nums">
                      {c.recipients > 0 ? t('admin.campaigns.sentOfValue', { sent: count.format(c.sent), total: count.format(c.recipients) }) : '—'}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </Panel>
    </div>
  );
}

// ------------------------------------------------------------------ one campaign

const EMPTY: CampaignInput = {
  name: '', topic: 'NEWS', subject: '', preheader: '', blocks: [{ type: 'HEADING', text: '' }, { type: 'TEXT', text: '' }],
  audience: { provinces: [], levels: [], boughtWithinDays: null, neverBought: false, brandIds: [] },
};

/** /admin/campaigns/new and /admin/campaigns/:id: the editor for drafts and scheduled campaigns, results after. */
export function CampaignPage() {
  const { t } = useTranslation();
  const { id } = useParams();
  const isNew = id === 'new';
  const campaign = useCampaign(isNew ? 0 : Number(id));
  if (isNew) return <CampaignEditor key="new" />;
  if (campaign.isPending) return <div aria-busy="true" className="grid gap-4"><Skeleton className="h-10 w-72" /><Skeleton className="h-96 w-full" /></div>;
  if (campaign.isError) {
    return (
      <div className="grid gap-4">
        <BackLink />
        {campaign.error instanceof ApiError && campaign.error.status === 404
          ? <EmptyState icon={<Mail className="size-8" aria-hidden="true" />} title={t('admin.campaigns.notFound')} />
          : <LoadError error={campaign.error} onRetry={() => void campaign.refetch()} />}
      </div>
    );
  }
  const c = campaign.data;
  return c.status === 'DRAFT' || c.status === 'SCHEDULED'
    ? <CampaignEditor key={c.id} campaign={c} />
    : <CampaignResults campaign={c} />;
}

function BackLink() {
  const { t } = useTranslation();
  return (
    <Link to="/admin/campaigns" className="inline-flex items-center gap-1.5 text-sm font-semibold underline-offset-4 hover:underline">
      <ArrowLeft className="size-4" aria-hidden="true" />{t('admin.campaigns.title')}
    </Link>
  );
}

function toInput(c: CampaignView): CampaignInput {
  return { name: c.name, topic: c.topic, subject: c.subject, preheader: c.preheader ?? '', blocks: c.blocks, audience: c.audience, version: c.version };
}

function CampaignEditor({ campaign }: { campaign?: CampaignView }) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  // A step that failed right after a new campaign was saved: its message and date move to the saved campaign's page (I44).
  const carried = useLocation().state as { error?: string; when?: string } | null;
  const [form, setForm] = useState<CampaignInput>(() => (campaign ? toInput(campaign) : EMPTY));
  const [error, setError] = useState<string | null>(carried?.error ?? null);
  const [fieldErrors, setFieldErrors] = useState<Record<string, string>>({});
  const [confirmSend, setConfirmSend] = useState(false);
  const [confirmDelete, setConfirmDelete] = useState(false);
  const [when, setWhen] = useState(carried?.when ?? '');
  const action = useCampaignAction();
  const preview = usePreview();
  const audienceCount = useAudienceCount(form.topic, form.audience);
  // One step at a time: a second click must not make and send a second campaign while the first is still saving, nor
  // in the moment before this page gives way to the saved campaign (a step that leaves returns true).
  const running = useRef(false);
  const [busy, setBusy] = useState(false);
  const once = async (step: () => Promise<boolean>) => {
    if (running.current) return;
    running.current = true;
    setBusy(true);
    if (await step()) return;
    running.current = false;
    setBusy(false);
  };
  /** A new campaign now has its own address. */
  const openSaved = (saved: CampaignView, failed?: string) => {
    if (campaign) return false;
    navigate(`/admin/campaigns/${saved.id}`, { replace: true, state: failed ? { error: failed, when } : null });
    return true;
  };
  const dirty = !campaign || JSON.stringify(toInput(campaign)) !== JSON.stringify({ ...form, version: campaign.version });

  const fail = (err: unknown) => {
    const fields: Record<string, string> = {};
    if (err instanceof ApiError) for (const f of err.fieldErrors) fields[f.field] = f.message;
    setFieldErrors(fields);
    const message = actionErrorMessage(t, err);
    setError(message);
    return message;
  };
  /** The editor stays open after a save, so the next one must name the version just written. */
  const adopt = (saved: CampaignView) =>
    setForm((now) => (now === form ? toInput(saved) : { ...now, version: saved.version }));
  const save = async (): Promise<CampaignView | null> => {
    setError(null);
    setFieldErrors({});
    try {
      const saved = campaign
        ? await action.mutateAsync({ kind: 'update', id: campaign.id, input: form })
        : await action.mutateAsync({ kind: 'create', input: form });
      adopt(saved as CampaignView);
      return saved as CampaignView;
    } catch (err) {
      fail(err);
      return null;
    }
  };
  const onSave = () => once(async () => {
    const saved = await save();
    if (!saved) return false;
    toast.success(t('admin.campaigns.saved'));
    return openSaved(saved);
  });
  /** Saves first when there are changes, then runs the step on the saved campaign. */
  const thenRun = (run: (saved: CampaignView) => Promise<void>) => once(async () => {
    setError(null);
    const saved = dirty ? await save() : campaign ?? null;
    if (!saved) return false;
    try {
      await run(saved);
    } catch (err) {
      return openSaved(saved, fail(err));
    }
    return openSaved(saved);
  });
  const setAudience = (change: Partial<Audience>) => setForm((f) => ({ ...f, audience: { ...f.audience, ...change } }));
  const setBlocks = (blocks: Block[]) => setForm((f) => ({ ...f, blocks }));
  // A count that failed says so: the number of the audience before it would be wrong.
  const people = audienceCount.isError ? undefined : audienceCount.data?.people;

  return (
    <div className="grid gap-6 [&>*]:min-w-0">
      <BackLink />
      <AdminPageHeader title={campaign ? campaign.name : t('admin.campaigns.new')}
        description={campaign?.status === 'SCHEDULED' && campaign.scheduledAt
          ? t('admin.campaigns.scheduledFor', { when: formatDateTime(campaign.scheduledAt) }) : t('admin.campaigns.editorIntro')}
        actions={campaign && <StatusBadge status={campaign.status} />} />
      <FormAlert message={error} />
      {campaign && !campaign.senderReady && (
        <p role="note" className="rounded-control border border-line bg-curb-soft p-3 text-sm">
          {t('admin.campaigns.senderMissing')}{' '}
          <Link to="/admin/settings" className="font-semibold underline underline-offset-4">{t('admin.campaigns.openSettings')}</Link>
        </p>
      )}

      <div className="grid items-start gap-6 xl:grid-cols-[minmax(0,1fr)_24rem]">
        <div className="grid gap-6 [&>*]:min-w-0">
          <Panel className="grid gap-4 p-5">
            <h2 className="text-lg font-bold">{t('admin.campaigns.details')}</h2>
            <div className="grid gap-4 sm:grid-cols-2">
              <TextField label={t('admin.campaigns.name')} required maxLength={120} value={form.name} error={fieldErrors.name}
                hint={t('admin.campaigns.nameHint')} onChange={(e) => setForm({ ...form, name: e.target.value })} />
              <SelectField label={t('admin.campaigns.topic')} value={form.topic} hint={t('admin.campaigns.topicHint')}
                onChange={(e) => setForm({ ...form, topic: e.target.value as Topic })}
                options={CAMPAIGN_TOPICS.map((v) => ({ value: v, label: t(`marketing.topics.${v}`) }))} />
            </div>
            <TextField label={t('admin.campaigns.subject')} required maxLength={150} value={form.subject} error={fieldErrors.subject}
              onChange={(e) => setForm({ ...form, subject: e.target.value })} />
            <TextField label={t('admin.campaigns.preheader')} maxLength={150} value={form.preheader} hint={t('admin.campaigns.preheaderHint')}
              error={fieldErrors.preheader} onChange={(e) => setForm({ ...form, preheader: e.target.value })} />
          </Panel>

          <AudiencePanel audience={form.audience} onChange={setAudience} people={people} loading={audienceCount.isFetching}
            error={fieldErrors.audience} />
          <BlocksPanel blocks={form.blocks} onChange={setBlocks} errors={fieldErrors} />
        </div>

        <div className="grid gap-6 xl:sticky xl:top-6">
          <Panel className="grid gap-4 p-5">
            <h2 className="text-lg font-bold">{t('admin.campaigns.sendTitle')}</h2>
            <p className="flex items-center gap-2 text-sm" aria-live="polite">
              <Users className="size-4 text-steel" aria-hidden="true" />
              {audienceCount.isError ? t('admin.campaigns.countFailed') : people === undefined ? t('admin.campaigns.counting') : t('admin.campaigns.people', { count: people, formatted: count.format(people) })}
            </p>
            {audienceCount.isError && (
              <Button variant="secondary" size="sm" className="justify-self-start" loading={audienceCount.isFetching}
                onClick={() => void audienceCount.refetch()}>{t('admin.campaigns.countAgain')}</Button>
            )}
            <div className="flex flex-wrap gap-2">
              <Button variant="secondary" loading={action.isPending && action.variables?.kind !== 'test'} disabled={busy || (!dirty && !!campaign)}
                onClick={() => void onSave()}>{t('admin.campaigns.saveDraft')}</Button>
              <Button variant="ghost" icon={<Send className="size-4" aria-hidden="true" />}
                loading={action.isPending && action.variables?.kind === 'test'} disabled={busy}
                onClick={() => void thenRun(async (saved) => {
                  const r = await action.mutateAsync({ kind: 'test', id: saved.id }) as { to: string };
                  toast.success(t('admin.campaigns.testSent', { to: r.to }));
                })}>{t('admin.campaigns.sendTest')}</Button>
            </div>
            <div className="grid gap-2 border-t border-line pt-4">
              <TextField label={t('admin.campaigns.scheduleAt')} type="datetime-local" value={when} hint={t('admin.campaigns.scheduleHint')}
                error={fieldErrors.at} onChange={(e) => setWhen(e.target.value)} />
              <Button variant="secondary" disabled={!when || busy}
                onClick={() => {
                  // Before anything is saved, so a wrong date changes nothing.
                  const at = storeTimeToIso(when);
                  if (!at || new Date(at).getTime() < Date.now() + 120_000) {
                    setError(t('admin.campaigns.scheduleFuture'));
                    return;
                  }
                  void thenRun(async (saved) => {
                    adopt(await action.mutateAsync({ kind: 'schedule', id: saved.id, version: saved.version, at }) as CampaignView);
                    toast.success(t('admin.campaigns.scheduled'));
                  });
                }}>{t('admin.campaigns.schedule')}</Button>
              {campaign?.status === 'SCHEDULED' && (
                <Button variant="ghost" disabled={busy || action.isPending} onClick={() => action.mutate({ kind: 'unschedule', id: campaign.id, version: campaign.version },
                  { onSuccess: (saved) => { adopt(saved as CampaignView); toast.success(t('admin.campaigns.unscheduled')); }, onError: fail })}>
                  {t('admin.campaigns.unschedule')}
                </Button>
              )}
            </div>
            <div className="grid gap-2 border-t border-line pt-4">
              <Button icon={<Send className="size-4" aria-hidden="true" />} disabled={!people || busy} onClick={() => setConfirmSend(true)}>
                {t('admin.campaigns.sendNow')}
              </Button>
              {campaign?.status === 'DRAFT' && (
                <Button variant="ghost" disabled={busy} icon={<Trash2 className="size-4" aria-hidden="true" />} onClick={() => setConfirmDelete(true)}>
                  {t('admin.campaigns.delete')}
                </Button>
              )}
            </div>
          </Panel>
          <Panel className="grid gap-3 p-5">
            <div className="flex items-center justify-between gap-3">
              <h2 className="text-lg font-bold">{t('admin.campaigns.preview')}</h2>
              <Button variant="secondary" size="sm" icon={<Eye className="size-4" aria-hidden="true" />} loading={preview.isPending}
                onClick={() => preview.mutate(form, { onError: fail })}>{t('admin.campaigns.updatePreview')}</Button>
            </div>
            {preview.data ? (
              <iframe title={t('admin.campaigns.previewFrame')} sandbox="" srcDoc={preview.data.html}
                className="h-[32rem] w-full rounded-control border border-line bg-paper" />
            ) : (
              <p className="text-sm text-steel">{t('admin.campaigns.previewHint')}</p>
            )}
          </Panel>
        </div>
      </div>

      <Dialog open={confirmSend} onClose={() => setConfirmSend(false)} title={t('admin.campaigns.confirmTitle')}
        footer={(
          <>
            <Button variant="ghost" onClick={() => setConfirmSend(false)}>{t('common.cancel')}</Button>
            <Button loading={busy} onClick={() => void thenRun(async (saved) => {
              await action.mutateAsync({ kind: 'schedule', id: saved.id, version: saved.version, at: null });
              setConfirmSend(false);
              toast.success(t('admin.campaigns.started'));
            })}>{t('admin.campaigns.sendNowConfirm')}</Button>
          </>
        )}>
        <p>{t('admin.campaigns.confirmBody', { count: people ?? 0, formatted: count.format(people ?? 0), topic: t(`marketing.topics.${form.topic}`) })}</p>
      </Dialog>
      {campaign && (
        <Dialog open={confirmDelete} onClose={() => setConfirmDelete(false)} title={t('admin.campaigns.deleteTitle')}
          footer={(
            <>
              <Button variant="ghost" onClick={() => setConfirmDelete(false)}>{t('common.cancel')}</Button>
              <Button variant="danger" loading={action.isPending}
                onClick={() => action.mutate({ kind: 'delete', id: campaign.id, version: campaign.version }, {
                  onSuccess: () => { toast.success(t('admin.campaigns.deleted')); navigate('/admin/campaigns'); },
                  onError: (err) => { setConfirmDelete(false); fail(err); },
                })}>{t('admin.campaigns.delete')}</Button>
            </>
          )}>
          <p>{t('admin.campaigns.deleteBody')}</p>
        </Dialog>
      )}
    </div>
  );
}

/** A search that failed is not an empty result. */
function SearchFailed({ error, onRetry }: { error: unknown; onRetry: () => void }) {
  const { t } = useTranslation();
  return (
    <div className="flex flex-wrap items-center gap-3">
      <p role="alert" className="text-sm font-semibold text-brick">{actionErrorMessage(t, error)}</p>
      <Button size="sm" variant="secondary" onClick={onRetry}>{t('errors.tryAgain')}</Button>
    </div>
  );
}

function AudiencePanel({ audience, onChange, people, loading, error }: {
  audience: Audience; onChange: (change: Partial<Audience>) => void; people?: number; loading: boolean; error?: string;
}) {
  const { t } = useTranslation();
  const [brandQ, setBrandQ] = useState('');
  const brands = useAdminBrands(brandQ, 1);
  const [brandNames, setBrandNames] = useState<Record<number, string>>({});
  const toggle = (list: string[], value: string, on: boolean) => (on ? [...list, value] : list.filter((v) => v !== value));
  return (
    <Panel className="grid gap-5 p-5">
      <div className="flex flex-wrap items-baseline justify-between gap-2">
        <h2 className="text-lg font-bold">{t('admin.campaigns.audience')}</h2>
        <p className={cn('text-sm font-semibold tabular-nums', loading && 'text-steel')}>
          {people === undefined ? '' : t('admin.campaigns.people', { count: people, formatted: count.format(people) })}
        </p>
      </div>
      <p className="text-sm text-steel">{t('admin.campaigns.audienceIntro')}</p>
      {error && <p role="alert" className="text-sm font-semibold text-brick">{error}</p>}
      <fieldset>
        <legend className="mb-2 text-sm font-semibold">{t('admin.campaigns.provinces')}</legend>
        <div className="grid grid-cols-3 gap-2 sm:grid-cols-5 lg:grid-cols-7">
          {PROVINCES.map((p) => (
            <Checkbox key={p} label={p} checked={audience.provinces.includes(p)}
              onChange={(e) => onChange({ provinces: toggle(audience.provinces, p, e.target.checked) })} />
          ))}
        </div>
      </fieldset>
      <fieldset>
        <legend className="mb-2 text-sm font-semibold">{t('admin.campaigns.levels')}</legend>
        <div className="flex flex-wrap gap-x-6 gap-y-2">
          {LEVELS.map((l) => (
            <Checkbox key={l} label={t(`admin.campaigns.level.${l}`)} checked={audience.levels.includes(l)}
              onChange={(e) => onChange({ levels: toggle(audience.levels, l, e.target.checked) })} />
          ))}
        </div>
      </fieldset>
      <div className="grid gap-4 sm:grid-cols-2 sm:items-start">
        <TextField label={t('admin.campaigns.boughtWithin')} type="number" min={1} max={730} inputMode="numeric"
          hint={t('admin.campaigns.boughtWithinHint')} value={audience.boughtWithinDays ?? ''}
          onChange={(e) => {
            const n = e.target.value === '' ? null : Math.min(730, Math.max(1, Number(e.target.value) || 1));
            onChange({ boughtWithinDays: n, ...(n !== null ? { neverBought: false } : {}) });
          }} />
        <Checkbox className="sm:mt-8" label={t('admin.campaigns.neverBought')} checked={audience.neverBought}
          onChange={(e) => onChange({ neverBought: e.target.checked, ...(e.target.checked ? { boughtWithinDays: null, brandIds: [] } : {}) })} />
      </div>
      <fieldset className="grid gap-2">
        <legend className="mb-2 text-sm font-semibold">{t('admin.campaigns.brands')}</legend>
        {audience.brandIds.length > 0 && (
          <ul className="flex flex-wrap gap-2">
            {audience.brandIds.map((id) => (
              <li key={id}>
                <button type="button" onClick={() => onChange({ brandIds: audience.brandIds.filter((b) => b !== id) })}
                  className="rounded-full border border-line px-3 py-1 text-sm hover:border-ink"
                  aria-label={t('admin.campaigns.removeBrand', { name: brandNames[id] ?? id })}>
                  {brandNames[id] ?? `#${id}`} ×
                </button>
              </li>
            ))}
          </ul>
        )}
        <TextField label={t('admin.campaigns.findBrand')} type="search" value={brandQ} maxLength={60}
          disabled={audience.neverBought} onChange={(e) => setBrandQ(e.target.value)} />
        {brandQ.trim() && brands.isError && <SearchFailed error={brands.error} onRetry={() => void brands.refetch()} />}
        {brandQ.trim() && !brands.isError && (
          <ul className="flex flex-wrap gap-2">
            {(brands.data?.items ?? []).filter((b) => !audience.brandIds.includes(b.id)).slice(0, 8).map((b) => (
              <li key={b.id}>
                <Button size="sm" variant="secondary" icon={<Plus className="size-4" aria-hidden="true" />}
                  onClick={() => {
                    setBrandNames((n) => ({ ...n, [b.id]: b.name }));
                    onChange({ brandIds: [...audience.brandIds, b.id] });
                  }}>{b.name}</Button>
              </li>
            ))}
          </ul>
        )}
      </fieldset>
    </Panel>
  );
}

function BlocksPanel({ blocks, onChange, errors }: { blocks: Block[]; onChange: (blocks: Block[]) => void; errors: Record<string, string> }) {
  const { t } = useTranslation();
  const set = (i: number, change: Partial<Block>) => onChange(blocks.map((b, n) => (n === i ? { ...b, ...change } : b)));
  const move = (i: number, by: -1 | 1) => {
    const next = [...blocks];
    const [b] = next.splice(i, 1);
    if (b) next.splice(i + by, 0, b);
    onChange(next);
  };
  const add = (type: BlockType) => onChange([...blocks, type === 'PRODUCTS' ? { type, colourwayIds: [] } : { type }]);
  return (
    <Panel className="grid gap-4 p-5">
      <h2 className="text-lg font-bold">{t('admin.campaigns.content')}</h2>
      {errors.blocks && <p role="alert" className="text-sm font-semibold text-brick">{errors.blocks}</p>}
      {blocks.length === 0 && <p className="text-sm text-steel">{t('admin.campaigns.noBlocks')}</p>}
      <ol className="grid gap-4">
        {blocks.map((b, i) => (
          <li key={i} className="grid gap-3 rounded-card border border-line p-4">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <h3 className="font-semibold">{t('admin.campaigns.blockTitle', { n: i + 1, type: t(`admin.campaigns.block.${b.type}`) })}</h3>
              <div className="flex gap-1">
                <Button size="sm" variant="ghost" disabled={i === 0} onClick={() => move(i, -1)}
                  aria-label={t('admin.campaigns.moveUp', { n: i + 1 })}><ArrowUp className="size-4" aria-hidden="true" /></Button>
                <Button size="sm" variant="ghost" disabled={i === blocks.length - 1} onClick={() => move(i, 1)}
                  aria-label={t('admin.campaigns.moveDown', { n: i + 1 })}><ArrowDown className="size-4" aria-hidden="true" /></Button>
                <Button size="sm" variant="ghost" onClick={() => onChange(blocks.filter((_, n) => n !== i))}
                  aria-label={t('admin.campaigns.removeBlock', { n: i + 1 })}><Trash2 className="size-4" aria-hidden="true" /></Button>
              </div>
            </div>
            <BlockFields block={b} index={i} onChange={(change) => set(i, change)} errors={errors} />
          </li>
        ))}
      </ol>
      <div className="flex flex-wrap items-center gap-2 border-t border-line pt-4">
        <span className="text-sm font-semibold">{t('admin.campaigns.addBlock')}</span>
        {BLOCK_TYPES.map((type) => (
          <Button key={type} size="sm" variant="secondary" disabled={blocks.length >= 30} icon={<Plus className="size-4" aria-hidden="true" />}
            onClick={() => add(type)}>{t(`admin.campaigns.block.${type}`)}</Button>
        ))}
      </div>
    </Panel>
  );
}

function BlockFields({ block, index, onChange, errors }: {
  block: Block; index: number; onChange: (change: Partial<Block>) => void; errors: Record<string, string>;
}) {
  const { t } = useTranslation();
  const err = (field: string) => errors[`blocks[${index}].${field}`];
  switch (block.type) {
    case 'HEADING':
      return <TextField label={t('admin.campaigns.headingText')} maxLength={150} value={block.text ?? ''} error={err('text')}
        onChange={(e) => onChange({ text: e.target.value })} />;
    case 'TEXT':
      return <TextAreaField label={t('admin.campaigns.text')} rows={5} maxLength={2000} value={block.text ?? ''} error={err('text')}
        hint={t('admin.campaigns.textHint')} onChange={(e) => onChange({ text: e.target.value })} />;
    case 'BUTTON':
      return (
        <div className="grid gap-4 sm:grid-cols-2">
          <TextField label={t('admin.campaigns.buttonLabel')} maxLength={60} value={block.label ?? ''} error={err('label')}
            onChange={(e) => onChange({ label: e.target.value })} />
          <TextField label={t('admin.campaigns.buttonPath')} maxLength={500} value={block.path ?? ''} error={err('path')}
            hint={t('admin.campaigns.buttonPathHint')} onChange={(e) => onChange({ path: e.target.value })} />
        </div>
      );
    case 'IMAGE':
      return <ImageFields block={block} onChange={onChange} mediaError={err('mediaId')} altError={err('alt')} />;
    case 'PRODUCTS':
      return <ProductFields block={block} onChange={onChange} error={err('colourwayIds')} />;
  }
}

function ImageFields({ block, onChange, mediaError, altError }: {
  block: Block; onChange: (change: Partial<Block>) => void; mediaError?: string; altError?: string;
}) {
  const { t } = useTranslation();
  const media = useMediaLibrary(true);
  return (
    <div className="grid gap-3">
      <fieldset>
        <legend className="mb-2 text-sm font-semibold">{t('admin.campaigns.photo')}</legend>
        {media.isPending ? <Skeleton className="h-24 w-full" /> : media.isError ? (
          <LoadError error={media.error} onRetry={() => void media.refetch()} />
        ) : media.data.length === 0 ? (
          <p className="text-sm text-steel">
            {t('admin.campaigns.noPhotos')}{' '}
            <Link to="/admin/homepage" className="font-semibold underline underline-offset-4">{t('admin.campaigns.photoLibrary')}</Link>
          </p>
        ) : (
          <div className="flex gap-2 overflow-x-auto pb-1" role="radiogroup" aria-label={t('admin.campaigns.photo')}>
            {media.data.map((m) => (
              <label key={m.id} className={cn('shrink-0 cursor-pointer rounded-control border-2 p-0.5',
                block.mediaId === m.id ? 'border-ink' : 'border-transparent')}>
                <input type="radio" name={`photo-${m.id}-${block.mediaId ?? 'none'}`} className="sr-only" checked={block.mediaId === m.id}
                  onChange={() => onChange({ mediaId: m.id, alt: block.alt || m.alt })} />
                <img src={m.url} alt={m.alt} className="h-20 w-28 object-cover" loading="lazy" />
              </label>
            ))}
          </div>
        )}
        {mediaError && <p className="mt-1 text-sm font-semibold text-brick">{mediaError}</p>}
      </fieldset>
      {!block.mediaId && !mediaError && <p className="flex items-center gap-1.5 text-sm text-steel"><ImageIcon className="size-4" aria-hidden="true" />{t('admin.campaigns.pickPhoto')}</p>}
      <TextField label={t('admin.campaigns.alt')} maxLength={300} value={block.alt ?? ''} error={altError}
        hint={t('admin.campaigns.altHint')} onChange={(e) => onChange({ alt: e.target.value })} />
    </div>
  );
}

function ProductFields({ block, onChange, error }: { block: Block; onChange: (change: Partial<Block>) => void; error?: string }) {
  const { t } = useTranslation();
  const [q, setQ] = useState('');
  const [search, setSearch] = useState('');
  const results = useCampaignProducts(search);
  const ids = block.colourwayIds ?? [];
  const chosen = usePickedProducts(ids);
  const known = useMemo(() => Object.fromEntries([...(results.data ?? []), ...(chosen.data ?? [])]
    .map((p) => [p.colourwayId, `${p.brandName} ${p.productName}, ${p.colourName}`])) as Record<number, string>, [results.data, chosen.data]);
  return (
    <div className="grid gap-3">
      <ul className="grid gap-2" aria-label={t('admin.campaigns.chosenProducts')}>
        {ids.map((id) => (
          <li key={id} className="flex items-center justify-between gap-2 rounded-control bg-offwhite px-3 py-2 text-sm">
            <span>{known[id] ?? `#${id}`}</span>
            <Button size="sm" variant="ghost" onClick={() => onChange({ colourwayIds: ids.filter((x) => x !== id) })}>
              {t('admin.campaigns.remove')}
            </Button>
          </li>
        ))}
      </ul>
      {error && <p className="text-sm font-semibold text-brick">{error}</p>}
      {ids.length < 4 && (
        <form role="search" className="flex flex-wrap items-end gap-2" onSubmit={(e) => { e.preventDefault(); setSearch(q.trim()); }}>
          <TextField className="min-w-0 flex-1" label={t('admin.campaigns.findProduct')} type="search" value={q} maxLength={80}
            onChange={(e) => setQ(e.target.value)} />
          <Button type="submit" variant="secondary" icon={<Search className="size-4" aria-hidden="true" />}>{t('admin.search')}</Button>
        </form>
      )}
      {ids.length < 4 && search && (
        results.isPending ? <Skeleton className="h-12 w-full" /> : results.isError ? (
          <SearchFailed error={results.error} onRetry={() => void results.refetch()} />
        ) : (results.data ?? []).length === 0 ? (
          <p className="text-sm text-steel">{t('admin.campaigns.noProducts')}</p>
        ) : (
          <ul className="grid gap-2">
            {(results.data ?? []).filter((p) => !ids.includes(p.colourwayId)).slice(0, 8).map((p) => (
              <li key={p.colourwayId} className="flex items-center justify-between gap-3 text-sm">
                <span>
                  <span className="font-semibold">{p.brandName} {p.productName}</span>, {p.colourName} · {money.format(p.price)}
                  {!p.live && <Badge className="ml-2">{t('admin.campaigns.notLive')}</Badge>}
                </span>
                <Button size="sm" variant="secondary" icon={<Plus className="size-4" aria-hidden="true" />}
                  onClick={() => onChange({ colourwayIds: [...ids, p.colourwayId] })}
                  aria-label={t('admin.campaigns.addProduct', { name: `${p.productName}, ${p.colourName}` })}>
                  {t('admin.campaigns.add')}
                </Button>
              </li>
            ))}
          </ul>
        )
      )}
    </div>
  );
}

// ------------------------------------------------------------------ results

function CampaignResults({ campaign: c }: { campaign: CampaignView }) {
  const { t } = useTranslation();
  const action = useCampaignAction();
  const [confirmCancel, setConfirmCancel] = useState(false);
  const r = c.results;
  const run = (kind: 'pause' | 'resume' | 'cancel', done: 'admin.campaigns.paused' | 'admin.campaigns.resumed' | 'admin.campaigns.cancelled') =>
    action.mutate({ kind, id: c.id, version: c.version }, {
      onSuccess: () => { setConfirmCancel(false); toast.success(t(done)); },
      onError: (err) => { setConfirmCancel(false); toast.error(actionErrorMessage(t, err)); },
    });
  const details = useMemo(() => [
    ['failed', r.failed], ['skipped', r.skipped], ['waiting', r.waiting], ['unsubscribed', r.unsubscribed], ['clicks', r.clicks],
  ] as const, [r]);
  return (
    <div className="grid gap-6 [&>*]:min-w-0">
      <BackLink />
      <AdminPageHeader title={c.name}
        description={c.startedAt ? t('admin.campaigns.startedAt', { when: formatDateTime(c.startedAt) }) : undefined}
        actions={(
          <>
            <StatusBadge status={c.status} />
            {c.status === 'SENDING' && <Button variant="secondary" loading={action.isPending} onClick={() => run('pause', 'admin.campaigns.paused')}>{t('admin.campaigns.pause')}</Button>}
            {c.status === 'PAUSED' && <Button loading={action.isPending} onClick={() => run('resume', 'admin.campaigns.resumed')}>{t('admin.campaigns.resume')}</Button>}
            {(c.status === 'SENDING' || c.status === 'PAUSED') && <Button variant="ghost" onClick={() => setConfirmCancel(true)}>{t('admin.campaigns.cancelSending')}</Button>}
          </>
        )} />
      <section aria-labelledby="results-heading" className="grid gap-4">
        <h2 id="results-heading" className="text-lg font-bold">{t('admin.campaigns.results')}</h2>
        <ul className="grid grid-cols-2 gap-4 lg:grid-cols-4">
          <StatCard tone="sky" icon={<Users className="size-5" aria-hidden="true" />} value={count.format(r.recipients)} label={t('admin.campaigns.r.recipients')} />
          <StatCard tone="mint" icon={<Mail className="size-5" aria-hidden="true" />} value={count.format(r.sent)} label={t('admin.campaigns.r.sent')} />
          <StatCard tone="amber" icon={<MousePointerClick className="size-5" aria-hidden="true" />} value={count.format(r.clickers)} label={t('admin.campaigns.r.clickers')} />
          <StatCard tone="violet" icon={<ShoppingBag className="size-5" aria-hidden="true" />} value={count.format(r.orders)}
            label={t('admin.campaigns.r.orders', { sales: money.format(r.sales) })} />
        </ul>
        <Panel className="p-5">
          <dl className="grid grid-cols-2 gap-4 sm:grid-cols-5">
            {details.map(([k, v]) => (
              <div key={k}>
                <dt className="text-sm text-steel">{t(`admin.campaigns.r.${k}`)}</dt>
                <dd className="font-display text-xl font-extrabold tabular-nums">{count.format(v)}</dd>
              </div>
            ))}
          </dl>
          <p className="mt-4 text-sm text-steel">{t('admin.campaigns.resultsNote')}</p>
        </Panel>
      </section>
      <div className="grid gap-6 lg:grid-cols-2 [&>*]:min-w-0">
        <Panel className="grid content-start gap-3 p-5">
          <h2 className="text-lg font-bold">{t('admin.campaigns.links')}</h2>
          {c.links.length === 0 ? <p className="text-sm text-steel">{t('admin.campaigns.noLinks')}</p> : (
            <table className="w-full text-left text-sm">
              <caption className="sr-only">{t('admin.campaigns.links')}</caption>
              <thead className="border-b border-line text-steel">
                <tr><th scope="col" className="py-2 font-semibold">{t('admin.campaigns.page')}</th><th scope="col" className="py-2 text-right font-semibold">{t('admin.campaigns.r.clicks')}</th></tr>
              </thead>
              <tbody>
                {c.links.map((l) => (
                  <tr key={l.path} className="border-b border-line last:border-0">
                    <td className="break-all py-2 pr-3">{l.path}</td><td className="py-2 text-right tabular-nums">{count.format(l.clicks)}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
        </Panel>
        <Panel className="grid content-start gap-2 p-5 text-sm">
          <h2 className="text-lg font-bold">{t('admin.campaigns.details')}</h2>
          <p><span className="text-steel">{t('admin.campaigns.topic')}:</span> {t(`marketing.topics.${c.topic}`)}</p>
          <p><span className="text-steel">{t('admin.campaigns.subject')}:</span> {c.subject}</p>
          {c.createdBy && <p><span className="text-steel">{t('admin.campaigns.createdBy')}:</span> {c.createdBy}</p>}
          {c.finishedAt && <p><span className="text-steel">{t('admin.campaigns.finishedAt')}:</span> {formatDateTime(c.finishedAt)}</p>}
        </Panel>
      </div>
      <Dialog open={confirmCancel} onClose={() => setConfirmCancel(false)} title={t('admin.campaigns.cancelTitle')}
        footer={(
          <>
            <Button variant="ghost" onClick={() => setConfirmCancel(false)}>{t('admin.campaigns.keepSending')}</Button>
            <Button variant="danger" loading={action.isPending} onClick={() => run('cancel', 'admin.campaigns.cancelled')}>{t('admin.campaigns.cancelSending')}</Button>
          </>
        )}>
        <p>{t('admin.campaigns.cancelBody', { count: r.waiting, formatted: count.format(r.waiting) })}</p>
      </Dialog>
    </div>
  );
}
