import { useDeferredValue, useState } from 'react';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router';
import { useForm, useWatch } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { z } from 'zod';
import { useTranslation } from 'react-i18next';
import type { TFunction } from 'i18next';
import { ArrowLeft, BadgePercent, Megaphone, Plus, Search, Trash2, X } from 'lucide-react';
import { Badge, type BadgeTone } from '@/components/ui/Badge';
import { Button, IconButton } from '@/components/ui/Button';
import { buttonClasses } from '@/components/ui/buttonStyles';
import { Dialog } from '@/components/ui/Dialog';
import { Checkbox, SelectField, TextAreaField, TextField } from '@/components/ui/Field';
import { EmptyState, Skeleton } from '@/components/ui/States';
import { toast } from '@/components/ui/toast-store';
import { AdminPageHeader, FormAlert, LoadError, Pagination, Panel } from '@/features/admin/components';
import { formatDateTime, saveErrorMessage } from '@/features/admin/format';
import {
  useCoupon, useDeleteOffer, useOffers, usePromotion, useSaveCoupon, useSavePromotion, useTargetOptions,
} from '@/features/admin/marketing/queries';
import type {
  CouponView, OfferKind, OfferRow, OfferStatus, OfferType, PromotionView, TargetType, TargetView,
} from '@/features/admin/marketing/types';
import { fromLocalInput, toLocalInput } from '@/features/admin/products/options';
import { applyServerErrors } from '@/features/auth/formErrors';
import { formatPrice } from '@/features/catalog/format';
import { LEVELS as REWARD_LEVELS } from '@/features/rewards/types';

const STATUS_TONES: Record<OfferStatus, BadgeTone> = {
  LIVE: 'success', SCHEDULED: 'accent', PAUSED: 'neutral', ENDED: 'neutral', USED_UP: 'dark',
};
const OFFER_TYPES: OfferType[] = ['PERCENT', 'FIXED', 'FREE_SHIPPING', 'BUY_X_GET_Y'];
const TARGET_TYPES: TargetType[] = ['PRODUCT', 'BRAND', 'CATEGORY'];

/** "20% off", "$10.00 off", "Free delivery", "Buy 2, get 1 free". */
function ruleText(t: TFunction, offer: Pick<OfferRow, 'type' | 'value' | 'buyQuantity' | 'getQuantity'>): string {
  switch (offer.type) {
    case 'PERCENT':
      return t('admin.offers.rule.percent', { value: offer.value ?? 0 });
    case 'FIXED':
      return t('admin.offers.rule.fixed', { amount: formatPrice(offer.value ?? 0) });
    case 'FREE_SHIPPING':
      return t('admin.offers.rule.freeShipping');
    case 'BUY_X_GET_Y':
      return (offer.value ?? 100) >= 100
        ? t('admin.offers.rule.bxgyFree', { buy: offer.buyQuantity ?? 0, get: offer.getQuantity ?? 0 })
        : t('admin.offers.rule.bxgy', { buy: offer.buyQuantity ?? 0, get: offer.getQuantity ?? 0, value: offer.value ?? 0 });
  }
}

function dates(t: TFunction, offer: { startsAt?: string; endsAt?: string }): string {
  if (!offer.startsAt && !offer.endsAt) return t('admin.offers.always');
  if (!offer.endsAt) return t('admin.offers.from', { date: formatDateTime(offer.startsAt ?? '') });
  if (!offer.startsAt) return t('admin.offers.until', { date: formatDateTime(offer.endsAt) });
  return t('admin.offers.between', { from: formatDateTime(offer.startsAt), to: formatDateTime(offer.endsAt) });
}

export function CouponsPage() {
  return <OffersList kind="coupons" />;
}

export function PromotionsPage() {
  return <OffersList kind="promotions" />;
}

function OffersList({ kind }: { kind: OfferKind }) {
  const { t } = useTranslation();
  const [params, setParams] = useSearchParams();
  const q = params.get('q') ?? '';
  const status = params.get('status') ?? '';
  const page = Math.max(1, Number(params.get('page')) || 1);
  const offers = useOffers(kind, q, status, page);
  const [search, setSearch] = useState(q);
  const coupons = kind === 'coupons';
  const statuses: OfferStatus[] = coupons
    ? ['LIVE', 'SCHEDULED', 'PAUSED', 'ENDED', 'USED_UP']
    : ['LIVE', 'SCHEDULED', 'PAUSED', 'ENDED'];

  const update = (changes: Record<string, string>) => {
    const copy = new URLSearchParams(params);
    for (const [key, value] of Object.entries(changes)) {
      if (value) copy.set(key, value);
      else copy.delete(key);
    }
    setParams(copy);
  };

  return (
    <div className="grid gap-6 [&>*]:min-w-0">
      <AdminPageHeader
        title={t(`admin.offers.${kind}.title`)}
        description={t(`admin.offers.${kind}.intro`)}
        actions={
          <Link to={`/admin/${kind}/new`} className={buttonClasses('primary', 'md')}>
            <Plus className="size-4" aria-hidden="true" />
            {t(`admin.offers.${kind}.add`)}
          </Link>
        }
      />

      <Panel>
        <form
          role="search"
          className="flex flex-wrap items-end gap-3 border-b border-line p-4"
          onSubmit={(event) => {
            event.preventDefault();
            update({ q: search.trim(), page: '' });
          }}
        >
          <div className="min-w-56 flex-1">
            <TextField label={t(`admin.offers.${kind}.search`)} type="search" value={search}
              onChange={(e) => setSearch(e.target.value)} />
          </div>
          <div className="w-48">
            <SelectField
              label={t('admin.status')}
              value={status}
              onChange={(e) => update({ status: e.target.value, page: '' })}
              options={[
                { value: '', label: t('admin.offers.allStatuses') },
                ...statuses.map((s) => ({ value: s, label: t(`admin.offers.status.${s}`) })),
              ]}
            />
          </div>
          <Button type="submit" variant="secondary" icon={<Search className="size-4" aria-hidden="true" />}>
            {t('admin.search')}
          </Button>
        </form>

        {offers.isPending ? (
          <div aria-busy="true" className="grid gap-2 p-4">
            {[0, 1, 2, 3].map((n) => <Skeleton key={n} className="h-12 w-full" />)}
          </div>
        ) : offers.isError ? (
          <LoadError error={offers.error} onRetry={() => void offers.refetch()} />
        ) : offers.data.items.length === 0 ? (
          <EmptyState
            icon={coupons ? <BadgePercent className="size-8" aria-hidden="true" /> : <Megaphone className="size-8" aria-hidden="true" />}
            title={q || status ? t('admin.offers.noMatch') : t(`admin.offers.${kind}.empty`)}
          />
        ) : (
          <div className="overflow-x-auto">
            <table className="w-full min-w-[52rem] text-left">
              <caption className="sr-only">{t(`admin.offers.${kind}.title`)}</caption>
              <thead className="border-b border-line text-sm text-steel">
                <tr>
                  <th scope="col" className="px-4 py-3 font-semibold">
                    {coupons ? t('admin.offers.code') : t('admin.offers.name')}
                  </th>
                  <th scope="col" className="px-4 py-3 font-semibold">{t('admin.offers.offer')}</th>
                  <th scope="col" className="px-4 py-3 font-semibold">{t('admin.offers.dates')}</th>
                  <th scope="col" className="px-4 py-3 font-semibold">{t('admin.status')}</th>
                  <th scope="col" className="px-4 py-3 text-right font-semibold">{t('admin.offers.paidOrders')}</th>
                  {!coupons && <th scope="col" className="px-4 py-3 text-right font-semibold">{t('admin.offers.discountGiven')}</th>}
                </tr>
              </thead>
              <tbody>
                {offers.data.items.map((offer) => (
                  <tr key={offer.id} className="border-b border-line last:border-0">
                    <td className="px-4 py-3">
                      <Link to={`/admin/${kind}/${offer.id}`} className="font-semibold underline-offset-2 hover:underline">
                        {coupons ? offer.code : offer.name}
                      </Link>
                      <div className="mt-1 flex flex-wrap gap-1">
                        {offer.membersOnly && <Badge>{t('admin.offers.membersOnlyShort')}</Badge>}
                        {coupons && offer.stackable && <Badge>{t('admin.offers.stackableShort')}</Badge>}
                      </div>
                    </td>
                    <td className="px-4 py-3 text-sm">{ruleText(t, offer)}</td>
                    <td className="px-4 py-3 text-sm text-steel">{dates(t, offer)}</td>
                    <td className="px-4 py-3">
                      <Badge tone={STATUS_TONES[offer.status]}>{t(`admin.offers.status.${offer.status}`)}</Badge>
                    </td>
                    <td className="px-4 py-3 text-right text-sm tabular-nums">
                      {coupons && offer.totalLimit
                        ? t('admin.offers.usesOfLimit', { used: offer.paidUses, limit: offer.totalLimit })
                        : offer.paidUses}
                    </td>
                    {!coupons && (
                      <td className="px-4 py-3 text-right text-sm tabular-nums">{formatPrice(offer.discountGiven ?? 0)}</td>
                    )}
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </Panel>
      {offers.data && (
        <Pagination page={offers.data.page} pageSize={offers.data.pageSize} total={offers.data.total}
          onPage={(next) => update({ page: String(next) })} />
      )}
    </div>
  );
}

// --- editor --------------------------------------------------------------------------------------

export function CouponEditorPage() {
  return <OfferEditorPage kind="coupons" />;
}

export function PromotionEditorPage() {
  return <OfferEditorPage kind="promotions" />;
}

function OfferEditorPage({ kind }: { kind: OfferKind }) {
  const { t } = useTranslation();
  const { id: idParam } = useParams();
  const id = idParam ? Number(idParam) : undefined;
  const coupon = useCoupon(kind === 'coupons' ? id : undefined);
  const promotion = usePromotion(kind === 'promotions' ? id : undefined);
  const loaded = kind === 'coupons' ? coupon : promotion;
  const title = id === undefined ? t(`admin.offers.${kind}.addTitle`) : t(`admin.offers.${kind}.editTitle`);

  return (
    <div className="grid gap-6 [&>*]:min-w-0">
      <Link to={`/admin/${kind}`} className="inline-flex items-center gap-1 text-sm font-semibold underline-offset-2 hover:underline">
        <ArrowLeft className="size-4" aria-hidden="true" />
        {t(`admin.offers.${kind}.back`)}
      </Link>
      <AdminPageHeader title={title} description={t(`admin.offers.${kind}.editorIntro`)} />
      {id === undefined ? (
        <OfferForm kind={kind} />
      ) : loaded.isError ? (
        <LoadError error={loaded.error} onRetry={() => void loaded.refetch()} />
      ) : !loaded.data ? (
        <Skeleton className="h-96 w-full" />
      ) : (
        <OfferForm key={loaded.data.version} kind={kind} offer={loaded.data} />
      )}
    </div>
  );
}

const optionalWhole = (t: TFunction, min: number, max: number) =>
  z.string().trim().refine((v) => v === '' || (/^\d+$/.test(v) && Number(v) >= min && Number(v) <= max),
    t('admin.offers.wholeBetween', { min, max }));
const optionalMoney = (t: TFunction) =>
  z.string().trim().refine((v) => v === '' || /^\d{1,6}(\.\d{1,2})?$/.test(v), t('admin.offers.moneyFormat'));
const toNumber = (v: string) => (v.trim() === '' ? undefined : Number(v));

function OfferForm({ kind, offer }: { kind: OfferKind; offer?: CouponView | PromotionView }) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const coupons = kind === 'coupons';
  const coupon = coupons ? (offer as CouponView | undefined) : undefined;
  const promotion = coupons ? undefined : (offer as PromotionView | undefined);
  const saveCoupon = useSaveCoupon();
  const savePromotion = useSavePromotion();
  const saving = saveCoupon.isPending || savePromotion.isPending;
  const [targets, setTargets] = useState<TargetView[]>(offer?.targets ?? []);
  const [formError, setFormError] = useState<string | null>(null);
  const [deleting, setDeleting] = useState(false);

  const schema = z.object({
    code: coupons
      ? z.string().trim().min(3, t('admin.offers.codeFormat')).max(40).regex(/^[A-Za-z0-9-]+$/, t('admin.offers.codeFormat'))
      : z.string(),
    name: coupons ? z.string() : z.string().trim().min(1, t('auth.required')).max(80),
    description: coupons ? z.string().trim().min(1, t('auth.required')).max(200) : z.string().trim().max(200),
    type: z.enum(['PERCENT', 'FIXED', 'FREE_SHIPPING', 'BUY_X_GET_Y']),
    value: z.string().trim(),
    buyQuantity: optionalWhole(t, 1, 20),
    getQuantity: optionalWhole(t, 1, 20),
    startsAt: z.string(),
    endsAt: z.string(),
    minSpend: optionalMoney(t),
    totalLimit: optionalWhole(t, 1, 1_000_000),
    perCustomerLimit: optionalWhole(t, 1, 100),
    firstOrderOnly: z.boolean(),
    stackable: z.boolean(),
    membersOnly: z.boolean(),
    minLevel: z.enum(['', 'STARTER', 'STREET', 'GOLD', 'ELITE']),
    earlyLevel: z.enum(['', 'STARTER', 'STREET', 'GOLD', 'ELITE']),
    earlyStartsAt: z.string(),
    includeReleases: z.boolean(),
    active: z.boolean(),
  }).superRefine((v, ctx) => {
    if (!coupons && (v.earlyLevel === '') !== (v.earlyStartsAt === '')) {
      ctx.addIssue({ code: 'custom', path: [v.earlyLevel === '' ? 'earlyLevel' : 'earlyStartsAt'], message: t('admin.offers.earlyBoth') });
    } else if (!coupons && v.earlyStartsAt && (!v.startsAt || new Date(v.earlyStartsAt) >= new Date(v.startsAt))) {
      ctx.addIssue({ code: 'custom', path: ['earlyStartsAt'], message: t('admin.offers.earlyBefore') });
    }
    if (v.type === 'PERCENT' || v.type === 'BUY_X_GET_Y') {
      const n = Number(v.value);
      if (!/^\d{1,3}(\.\d{1,2})?$/.test(v.value) || n < 1 || n > 100) {
        ctx.addIssue({ code: 'custom', path: ['value'], message: t('admin.offers.percentRange') });
      }
    }
    if (v.type === 'FIXED' && (!/^\d{1,5}(\.\d{1,2})?$/.test(v.value) || Number(v.value) < 0.01)) {
      ctx.addIssue({ code: 'custom', path: ['value'], message: t('admin.offers.moneyFormat') });
    }
    if (v.type === 'BUY_X_GET_Y') {
      if (!v.buyQuantity) ctx.addIssue({ code: 'custom', path: ['buyQuantity'], message: t('auth.required') });
      if (!v.getQuantity) ctx.addIssue({ code: 'custom', path: ['getQuantity'], message: t('auth.required') });
    }
    if (v.startsAt && v.endsAt && new Date(v.endsAt) <= new Date(v.startsAt)) {
      ctx.addIssue({ code: 'custom', path: ['endsAt'], message: t('admin.offers.endAfterStart') });
    }
  });
  type Values = z.infer<typeof schema>;
  const { register, handleSubmit, formState, setError, control } = useForm<Values>({
    resolver: zodResolver(schema),
    defaultValues: {
      code: coupon?.code ?? '',
      name: promotion?.name ?? '',
      description: offer?.description ?? '',
      type: offer?.type ?? 'PERCENT',
      value: offer?.value === undefined ? (offer ? '' : '20') : String(offer.value),
      buyQuantity: offer?.buyQuantity === undefined ? '' : String(offer.buyQuantity),
      getQuantity: offer?.getQuantity === undefined ? '' : String(offer.getQuantity),
      startsAt: toLocalInput(offer?.startsAt),
      endsAt: toLocalInput(offer?.endsAt),
      minSpend: offer?.minSpend ? String(offer.minSpend) : '',
      totalLimit: coupon?.totalLimit === undefined ? '' : String(coupon.totalLimit),
      perCustomerLimit: coupon?.perCustomerLimit === undefined ? (coupon ? '' : '1') : String(coupon.perCustomerLimit),
      firstOrderOnly: coupon?.firstOrderOnly ?? false,
      stackable: coupon?.stackable ?? false,
      membersOnly: offer?.membersOnly ?? false,
      minLevel: offer?.minLevel ?? '',
      earlyLevel: promotion?.earlyLevel ?? '',
      earlyStartsAt: toLocalInput(promotion?.earlyStartsAt),
      includeReleases: offer?.includeReleases ?? false,
      active: offer?.active ?? true,
    },
  });
  const e = formState.errors;
  const type = useWatch({ control, name: 'type' });

  const onSubmit = handleSubmit(async (v) => {
    setFormError(null);
    const common = {
      type: v.type,
      value: v.type === 'FREE_SHIPPING' ? undefined : toNumber(v.value),
      buyQuantity: v.type === 'BUY_X_GET_Y' ? toNumber(v.buyQuantity) : undefined,
      getQuantity: v.type === 'BUY_X_GET_Y' ? toNumber(v.getQuantity) : undefined,
      startsAt: fromLocalInput(v.startsAt) ?? undefined,
      endsAt: fromLocalInput(v.endsAt) ?? undefined,
      minSpend: toNumber(v.minSpend),
      membersOnly: v.membersOnly,
      minLevel: v.minLevel === '' ? undefined : v.minLevel,
      includeReleases: v.includeReleases,
      active: v.active,
      targets: targets.map(({ type: targetType, id, excluded }) => ({ type: targetType, id, excluded })),
      version: offer?.version,
    };
    try {
      if (coupons) {
        const saved = await saveCoupon.mutateAsync({
          id: offer?.id,
          input: {
            ...common, code: v.code.trim(), description: v.description.trim(), totalLimit: toNumber(v.totalLimit),
            perCustomerLimit: toNumber(v.perCustomerLimit), firstOrderOnly: v.firstOrderOnly, stackable: v.stackable,
          },
        });
        toast.success(t('admin.offers.coupons.saved', { name: saved.code }));
        if (!offer) void navigate(`/admin/coupons/${saved.id}`, { replace: true });
      } else {
        const saved = await savePromotion.mutateAsync({
          id: offer?.id,
          input: {
            ...common, name: v.name.trim(), description: v.description.trim() || undefined,
            earlyLevel: v.earlyLevel === '' ? undefined : v.earlyLevel, earlyStartsAt: fromLocalInput(v.earlyStartsAt) ?? undefined,
          },
        });
        toast.success(t('admin.offers.promotions.saved', { name: saved.name }));
        if (!offer) void navigate(`/admin/promotions/${saved.id}`, { replace: true });
      }
    } catch (error) {
      const fields = ['code', 'name', 'description', 'value', 'buyQuantity', 'getQuantity', 'endsAt', 'minSpend',
        'totalLimit', 'perCustomerLimit', 'minLevel', 'earlyLevel', 'earlyStartsAt'] as const;
      const message = applyServerErrors(t, error, setError, fields);
      setFormError(message === null ? null : saveErrorMessage(t, error));
    }
  });

  const valueLabel = type === 'FIXED' ? t('admin.offers.amountOff')
    : type === 'BUY_X_GET_Y' ? t('admin.offers.percentOffFree') : t('admin.offers.percentOff');

  return (
    <>
    <form noValidate onSubmit={onSubmit} className="grid gap-6 lg:grid-cols-[minmax(0,1fr)_22rem] lg:items-start">
      <div className="grid gap-6">
        <FormAlert message={formError} />
        <Panel className="grid gap-4 p-5">
          <h2 className="text-lg font-bold">{t('admin.offers.basics')}</h2>
          {coupons ? (
            <TextField label={t('admin.offers.code')} hint={t('admin.offers.codeHint')} required autoCapitalize="characters"
              className="font-mono uppercase" error={e.code?.message} {...register('code')} />
          ) : (
            <TextField label={t('admin.offers.name')} hint={t('admin.offers.nameHint')} required error={e.name?.message}
              {...register('name')} />
          )}
          <TextAreaField label={t('admin.offers.description')} hint={t('admin.offers.descriptionHint')} rows={2}
            required={coupons} error={e.description?.message} {...register('description')} />
          <div className="grid gap-4 sm:grid-cols-2">
            <SelectField label={t('admin.offers.type')} required error={e.type?.message} {...register('type')}
              options={OFFER_TYPES.map((value) => ({ value, label: t(`admin.offers.types.${value}`) }))} />
            {type !== 'FREE_SHIPPING' && (
              <TextField label={valueLabel} inputMode="decimal" required error={e.value?.message} {...register('value')} />
            )}
          </div>
          {type === 'BUY_X_GET_Y' && (
            <div className="grid gap-4 sm:grid-cols-2">
              <TextField label={t('admin.offers.buyQuantity')} inputMode="numeric" required error={e.buyQuantity?.message}
                {...register('buyQuantity')} />
              <TextField label={t('admin.offers.getQuantity')} inputMode="numeric" required error={e.getQuantity?.message}
                {...register('getQuantity')} />
            </div>
          )}
          <TextField label={t('admin.offers.minSpend')} hint={t('admin.offers.minSpendHint')} inputMode="decimal"
            error={e.minSpend?.message} {...register('minSpend')} />
        </Panel>

        <Panel className="grid gap-4 p-5">
          <h2 className="text-lg font-bold">{t('admin.offers.schedule')}</h2>
          <p className="text-sm text-steel">{t('admin.offers.scheduleHint')}</p>
          <div className="grid gap-4 sm:grid-cols-2">
            <TextField label={t('admin.offers.startsAt')} type="datetime-local" error={e.startsAt?.message} {...register('startsAt')} />
            <TextField label={t('admin.offers.endsAt')} type="datetime-local" error={e.endsAt?.message} {...register('endsAt')} />
          </div>
          {!coupons && (
            <div className="grid gap-4 sm:grid-cols-2">
              <SelectField label={t('admin.offers.earlyLevel')} hint={t('admin.offers.earlyLevelHint')} error={e.earlyLevel?.message}
                {...register('earlyLevel')} options={[{ value: '', label: t('admin.offers.noEarly') },
                  ...REWARD_LEVELS.filter((l) => l !== 'STARTER').map((value) => ({ value, label: t('admin.offers.levelAndUp', { level: t(`admin.rewards.levels.${value}`) }) }))]} />
              <TextField label={t('admin.offers.earlyStartsAt')} type="datetime-local" error={e.earlyStartsAt?.message} {...register('earlyStartsAt')} />
            </div>
          )}
        </Panel>

        <TargetPicker targets={targets} onChange={setTargets} />
      </div>

      <div className="grid gap-6">
        <Panel className="grid gap-4 p-5">
          <h2 className="text-lg font-bold">{t('admin.offers.rules')}</h2>
          {offer && (
            <p className="flex flex-wrap items-center gap-2 text-sm">
              <Badge tone={STATUS_TONES[offer.status]}>{t(`admin.offers.status.${offer.status}`)}</Badge>
              {t('admin.offers.paidOrdersCount', { count: offer.paidUses })}
              {promotion?.discountGiven !== undefined && ` · ${t('admin.offers.savedTotal', { amount: formatPrice(promotion.discountGiven) })}`}
            </p>
          )}
          <Checkbox label={t('admin.offers.activeLabel')} {...register('active')} />
          <Checkbox label={t('admin.offers.membersOnlyLabel')} {...register('membersOnly')} />
          <SelectField label={t('admin.offers.minLevel')} hint={t('admin.offers.minLevelHint')} error={e.minLevel?.message}
            {...register('minLevel')} options={[{ value: '', label: t('admin.offers.anyone') },
              ...REWARD_LEVELS.map((value) => ({ value, label: t('admin.offers.levelAndUp', { level: t(`admin.rewards.levels.${value}`) }) }))]} />
          <Checkbox label={t('admin.offers.includeReleasesLabel')} {...register('includeReleases')} />
          {coupons && (
            <>
              <Checkbox label={t('admin.offers.stackableLabel')} {...register('stackable')} />
              <Checkbox label={t('admin.offers.firstOrderLabel')} {...register('firstOrderOnly')} />
              <TextField label={t('admin.offers.totalLimit')} hint={t('admin.offers.totalLimitHint')} inputMode="numeric"
                error={e.totalLimit?.message} {...register('totalLimit')} />
              <TextField label={t('admin.offers.perCustomerLimit')} hint={t('admin.offers.perCustomerHint')}
                inputMode="numeric" error={e.perCustomerLimit?.message} {...register('perCustomerLimit')} />
            </>
          )}
          {!coupons && <p className="rounded-control bg-offwhite p-3 text-sm text-steel">{t('admin.offers.promotionNote')}</p>}
          <div className="flex flex-wrap gap-3 pt-2">
            <Button type="submit" loading={saving}>{t('admin.save')}</Button>
            {offer?.deletable && (
              <Button variant="ghost" icon={<Trash2 className="size-4" aria-hidden="true" />} onClick={() => setDeleting(true)}>
                {t('admin.delete')}
              </Button>
            )}
          </div>
          {offer && !offer.deletable && <p className="text-sm text-steel">{t('admin.offers.cannotDelete')}</p>}
        </Panel>
      </div>
    </form>
    {offer && <DeleteOfferDialog kind={kind} offer={offer} open={deleting} onClose={() => setDeleting(false)} />}
    </>
  );
}

/** Products, brands and categories the offer applies to (empty: everything) or never applies to. */
function TargetPicker({ targets, onChange }: { targets: TargetView[]; onChange: (next: TargetView[]) => void }) {
  const { t } = useTranslation();
  const [type, setType] = useState<TargetType>('BRAND');
  const [q, setQ] = useState('');
  const deferred = useDeferredValue(q.trim());
  const options = useTargetOptions(type, deferred);
  const chosen = new Set(targets.map((target) => `${target.type}:${target.id}`));
  const included = targets.filter((target) => !target.excluded);
  const excluded = targets.filter((target) => target.excluded);

  const add = (option: { type: TargetType; id: number; name: string }, isExcluded: boolean) =>
    onChange([...targets, { ...option, excluded: isExcluded }]);
  const remove = (target: TargetView) =>
    onChange(targets.filter((other) => !(other.type === target.type && other.id === target.id)));

  const list = (items: TargetView[], label: string, empty: string) => (
    <div className="grid gap-2">
      <h3 className="text-sm font-semibold">{label}</h3>
      {items.length === 0 ? (
        <p className="text-sm text-steel">{empty}</p>
      ) : (
        <ul className="flex flex-wrap gap-2">
          {items.map((target) => (
            <li key={`${target.type}:${target.id}`}
              className="flex items-center gap-1 rounded-control border border-line bg-offwhite py-1 pr-1 pl-3 text-sm">
              <span className="text-steel">{t(`admin.offers.targetTypes.${target.type}`)}:</span> {target.name}
              <IconButton label={t('admin.offers.removeTarget', { name: target.name })} onClick={() => remove(target)}>
                <X className="size-4" aria-hidden="true" />
              </IconButton>
            </li>
          ))}
        </ul>
      )}
    </div>
  );

  return (
    <Panel className="grid gap-4 p-5">
      <h2 className="text-lg font-bold">{t('admin.offers.appliesTo')}</h2>
      {list(included, t('admin.offers.onlyThese'), t('admin.offers.everything'))}
      {list(excluded, t('admin.offers.neverThese'), t('admin.offers.noExclusions'))}
      <div className="grid gap-3 border-t border-line pt-4">
        <div className="grid gap-3 sm:grid-cols-[12rem_minmax(0,1fr)]">
          <SelectField label={t('admin.offers.findType')} value={type} onChange={(e) => setType(e.target.value as TargetType)}
            options={TARGET_TYPES.map((value) => ({ value, label: t(`admin.offers.targetTypes.${value}`) }))} />
          <TextField label={t('admin.offers.findLabel')} type="search" value={q} onChange={(e) => setQ(e.target.value)} />
        </div>
        {options.isError ? (
          <LoadError error={options.error} onRetry={() => void options.refetch()} />
        ) : (
          <ul className="grid max-h-64 gap-1 overflow-y-auto" aria-busy={options.isFetching || undefined}
            aria-label={t('admin.offers.matches')}>
            {(options.data ?? []).filter((option) => !chosen.has(`${option.type}:${option.id}`)).map((option) => (
              <li key={`${option.type}:${option.id}`} className="flex flex-wrap items-center justify-between gap-2 rounded-control px-2 py-1.5 hover:bg-offwhite">
                <span className="text-sm">{option.name}</span>
                <span className="flex gap-2">
                  <Button size="sm" variant="secondary" onClick={() => add(option, false)}
                    aria-label={t('admin.offers.includeNamed', { name: option.name })}>
                    {t('admin.offers.include')}
                  </Button>
                  <Button size="sm" variant="ghost" onClick={() => add(option, true)}
                    aria-label={t('admin.offers.excludeNamed', { name: option.name })}>
                    {t('admin.offers.exclude')}
                  </Button>
                </span>
              </li>
            ))}
            {options.data?.length === 0 && <li className="px-2 text-sm text-steel">{t('admin.offers.noTargets')}</li>}
          </ul>
        )}
      </div>
    </Panel>
  );
}

function DeleteOfferDialog({ kind, offer, open, onClose }: {
  kind: OfferKind; offer: CouponView | PromotionView; open: boolean; onClose: () => void;
}) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const remove = useDeleteOffer(kind);
  const name = 'code' in offer ? offer.code : offer.name;
  return (
    <Dialog
      open={open}
      onClose={onClose}
      title={t(`admin.offers.${kind}.deleteTitle`)}
      description={t('admin.offers.deleteBody', { name })}
      footer={
        <div className="flex flex-wrap justify-end gap-3">
          <Button variant="ghost" onClick={onClose}>{t('common.cancel')}</Button>
          <Button variant="danger" loading={remove.isPending} onClick={() =>
            remove.mutate({ id: offer.id, version: offer.version }, {
              onSuccess: () => {
                toast.success(t('admin.offers.deleted', { name }));
                void navigate(`/admin/${kind}`);
              },
              onError: (error) => toast.error(saveErrorMessage(t, error)),
            })}>
            {t('admin.delete')}
          </Button>
        </div>
      }
    >
      <p className="text-sm text-steel">{t('admin.cannotUndo')}</p>
    </Dialog>
  );
}
