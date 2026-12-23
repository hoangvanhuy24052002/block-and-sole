import { useRef, useState } from 'react';
import { Link, useParams } from 'react-router';
import { useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { z } from 'zod';
import { useTranslation } from 'react-i18next';
import { ArrowLeft, ExternalLink, ImagePlus, Store, Trash2 } from 'lucide-react';
import { Badge } from '@/components/ui/Badge';
import { Button, IconButton } from '@/components/ui/Button';
import { Checkbox, SelectField, TextAreaField, TextField } from '@/components/ui/Field';
import { EmptyState, Skeleton } from '@/components/ui/States';
import { toast } from '@/components/ui/toast-store';
import { ConfirmDelete } from '@/features/admin/ConfirmDelete';
import { AdminPageHeader, FormAlert, LoadError, Panel } from '@/features/admin/components';
import { actionErrorMessage, PROVINCES } from '@/features/admin/inventory/options';
import { useAdminStore, useAdminStores, useStoreAction } from '@/features/admin/stores/queries';
import { TIME_ZONES, type AdminStore, type DayInput } from '@/features/admin/stores/types';
import { applyServerErrors } from '@/features/auth/formErrors';
import { formatStoreDate, formatStoreTime } from '@/features/stores/format';

const TIME = /^([01][0-9]|2[0-3]):[0-5][0-9]$/;
const PLAIN = /^[^<>]*$/;
const DAY_KEYS = ['mon', 'tue', 'wed', 'thu', 'fri', 'sat', 'sun'] as const;

/** /admin/stores: stores and what the public store locator shows for each. */
export function StoresAdminPage() {
  const { t } = useTranslation();
  const stores = useAdminStores();
  return (
    <div className="grid gap-6 [&>*]:min-w-0">
      <AdminPageHeader title={t('admin.stores.title')} description={t('admin.stores.intro')} />
      <Panel>
        {stores.isPending ? (
          <div aria-busy="true" className="grid gap-2 p-4">{[0, 1].map((n) => <Skeleton key={n} className="h-12 w-full" />)}</div>
        ) : stores.isError ? (
          <LoadError error={stores.error} onRetry={() => void stores.refetch()} />
        ) : stores.data.length === 0 ? (
          <EmptyState icon={<Store className="size-8" aria-hidden="true" />} title={t('admin.stores.empty')} body={t('admin.stores.emptyBody')} />
        ) : (
          <div className="overflow-x-auto" tabIndex={0} role="region" aria-label={t('admin.stores.title')}>
            <table className="w-full min-w-[44rem] text-left text-sm">
              <caption className="sr-only">{t('admin.stores.title')}</caption>
              <thead className="border-b border-line text-steel">
                <tr>
                  <th scope="col" className="px-4 py-3 font-semibold">{t('admin.stores.store')}</th>
                  <th scope="col" className="px-3 py-3 font-semibold">{t('admin.locations.place')}</th>
                  <th scope="col" className="px-3 py-3 font-semibold">{t('admin.stores.locator')}</th>
                  <th scope="col" className="px-3 py-3 font-semibold">{t('admin.stores.pickup')}</th>
                  <th scope="col" className="px-4 py-3 text-right font-semibold">{t('admin.stores.photos')}</th>
                </tr>
              </thead>
              <tbody>
                {stores.data.map((s) => (
                  <tr key={s.id} className="border-b border-line last:border-0">
                    <td className="px-4 py-3">
                      <Link to={`/admin/stores/${s.id}`} className="font-semibold hover:underline">{s.name}</Link>
                      <p className="font-mono text-steel">{s.code}</p>
                    </td>
                    <td className="px-3 py-3">{[s.city, s.province].filter(Boolean).join(', ') || '—'}</td>
                    <td className="px-3 py-3">
                      {!s.active ? <Badge>{t('admin.inactive')}</Badge>
                        : s.listed ? <Badge tone="success">{t('admin.stores.listed')}</Badge>
                          : <Badge>{t('admin.stores.hidden')}</Badge>}
                    </td>
                    <td className="px-3 py-3">{s.offersPickup ? t('admin.stores.yes') : t('admin.stores.no')}</td>
                    <td className="px-4 py-3 text-right tabular-nums">{s.images}</td>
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

/** /admin/stores/:id: details, weekly hours, holiday hours and photos. Each section saves on its own. */
export function StoreEditorPage() {
  const { t } = useTranslation();
  const id = Number(useParams().id);
  const store = useAdminStore(id);
  return (
    <div className="grid gap-6 [&>*]:min-w-0">
      <Link to="/admin/stores" className="inline-flex items-center gap-1 text-sm font-semibold hover:underline">
        <ArrowLeft className="size-4" aria-hidden="true" />{t('admin.stores.back')}
      </Link>
      {store.isPending ? (
        <Skeleton className="h-96 w-full" />
      ) : store.isError ? (
        <LoadError error={store.error} onRetry={() => void store.refetch()} />
      ) : (
        <>
          <AdminPageHeader title={store.data.name} description={`${store.data.code} · ${t('admin.stores.editorIntro')}`}
            actions={store.data.listed && store.data.slug ? (
              <a href={`/stores/${store.data.slug}`} target="_blank" rel="noreferrer" className="inline-flex items-center gap-1 text-sm font-semibold hover:underline">
                {t('admin.stores.viewPublic')}<ExternalLink className="size-4" aria-hidden="true" />
                <span className="sr-only">{t('admin.opensNewTab')}</span>
              </a>
            ) : undefined} />
          <DetailsForm key={`d-${id}`} store={store.data} />
          <HoursForm key={`h-${id}`} store={store.data} />
          <Holidays store={store.data} />
          <Photos store={store.data} />
        </>
      )}
    </div>
  );
}

function detailValues(store: AdminStore) {
  return {
    slug: store.slug ?? '', addressLine1: store.addressLine1 ?? '', addressLine2: store.addressLine2 ?? '',
    city: store.city ?? '', province: store.province ?? '', postalCode: store.postalCode ?? '', phone: store.phone ?? '',
    description: store.description ?? '', timeZone: store.timeZone, offersPickup: store.offersPickup, listed: store.listed,
  };
}

/** Follows the saved store, but keeps what is typed here when another section is saved (I49). */
function DetailsForm({ store }: { store: AdminStore }) {
  const { t } = useTranslation();
  const action = useStoreAction(store.id);
  const [formError, setFormError] = useState<string | null>(null);
  const plain = t('admin.stores.plainText');
  const schema = z.object({
    slug: z.string().trim().min(1, t('auth.required')).max(80).regex(/^[a-z0-9]+(-[a-z0-9]+)*$/, t('admin.slugInvalid')),
    addressLine1: z.string().trim().min(1, t('auth.required')).max(120).regex(PLAIN, plain),
    addressLine2: z.string().trim().max(120).regex(PLAIN, plain),
    city: z.string().trim().min(1, t('auth.required')).max(80).regex(PLAIN, plain),
    province: z.string().min(1, t('auth.required')),
    postalCode: z.string().trim().regex(/^[A-Za-z][0-9][A-Za-z] ?[0-9][A-Za-z][0-9]$/, t('admin.stores.postalInvalid')),
    phone: z.string().trim().max(20).regex(/^[0-9 ()+.-]*$/, t('admin.stores.phoneInvalid')),
    description: z.string().trim().max(500).regex(PLAIN, plain),
    timeZone: z.string(),
    offersPickup: z.boolean(),
    listed: z.boolean(),
  });
  type Values = z.infer<typeof schema>;
  const { register, handleSubmit, formState, setError, reset } = useForm<Values>({
    resolver: zodResolver(schema), values: detailValues(store), resetOptions: { keepDirtyValues: true },
  });
  const e = formState.errors;
  const onSubmit = handleSubmit(async (v) => {
    setFormError(null);
    try {
      const saved = await action.mutateAsync({ kind: 'details', input: {
        ...v, addressLine2: v.addressLine2 || undefined, phone: v.phone || undefined, description: v.description || undefined,
        version: store.version,
      } });
      reset(detailValues(saved));
      toast.success(t('admin.stores.saved'));
    } catch (error) {
      const message = applyServerErrors(t, error, setError, ['slug', 'addressLine1', 'addressLine2', 'city', 'province', 'postalCode', 'phone', 'description', 'timeZone', 'listed']);
      setFormError(message === null ? null : actionErrorMessage(t, error));
    }
  });
  return (
    <Panel className="p-5">
      <form noValidate onSubmit={onSubmit} className="grid gap-4" aria-labelledby="store-details">
        <h2 id="store-details" className="text-lg font-bold">{t('admin.stores.details')}</h2>
        <FormAlert message={formError} />
        <div className="grid gap-4 sm:grid-cols-2">
          <TextField label={t('admin.slug')} required hint={t('admin.stores.slugHint')} error={e.slug?.message} {...register('slug')} />
          <SelectField label={t('admin.stores.timeZone')} required {...register('timeZone')}
            options={TIME_ZONES.map((z) => ({ value: z, label: t(`admin.stores.zones.${z}`) }))} />
        </div>
        <div className="grid gap-4 sm:grid-cols-2">
          <TextField label={t('admin.stores.address1')} required autoComplete="off" error={e.addressLine1?.message} {...register('addressLine1')} />
          <TextField label={t('admin.stores.address2')} hint={t('admin.optional')} autoComplete="off" error={e.addressLine2?.message} {...register('addressLine2')} />
        </div>
        <div className="grid gap-4 sm:grid-cols-3">
          <TextField label={t('admin.locations.city')} required error={e.city?.message} {...register('city')} />
          <SelectField label={t('admin.locations.province')} required error={e.province?.message} {...register('province')}
            options={[{ value: '', label: t('admin.choose') }, ...PROVINCES.map((p) => ({ value: p, label: p }))]} />
          <TextField label={t('admin.stores.postal')} required className="uppercase" error={e.postalCode?.message} {...register('postalCode')} />
        </div>
        <TextField label={t('admin.stores.phone')} hint={t('admin.optional')} type="tel" error={e.phone?.message} {...register('phone')} />
        <TextAreaField label={t('admin.description')} hint={t('admin.stores.descriptionHint')} rows={3} maxLength={500}
          error={e.description?.message} {...register('description')} />
        <Checkbox label={t('admin.stores.pickupLabel')} {...register('offersPickup')} />
        <Checkbox label={t('admin.stores.listedLabel')} disabled={!store.active} {...register('listed')} />
        {e.listed?.message && <p className="text-sm text-brick">{e.listed.message}</p>}
        <p className="text-sm text-steel">{t('admin.stores.listedRule')}</p>
        <div className="flex justify-end">
          <Button type="submit" loading={action.isPending}>{t('admin.save')}</Button>
        </div>
      </form>
    </Panel>
  );
}

function HoursForm({ store }: { store: AdminStore }) {
  const { t } = useTranslation();
  const action = useStoreAction(store.id);
  /** Only the days changed here; the others follow the saved store (I49). */
  const [edits, setEdits] = useState<Record<number, Required<DayInput>>>({});
  const days = [1, 2, 3, 4, 5, 6, 7].map((day) => {
    const d = store.week.find((w) => w.day === day);
    return edits[day] ?? { day, opensAt: d?.opensAt ?? '', closesAt: d?.closesAt ?? '' };
  });
  const [error, setError] = useState<string | null>(null);
  const set = (day: number, change: Partial<DayInput>) => {
    const now = days.find((d) => d.day === day);
    if (now) setEdits((all) => ({ ...all, [day]: { ...now, ...change } }));
  };
  return (
    <Panel className="p-5">
      <form noValidate className="grid gap-4" aria-labelledby="store-hours"
        onSubmit={(ev) => {
          ev.preventDefault();
          for (const d of days) {
            const both = Boolean(d.opensAt) === Boolean(d.closesAt);
            if (!both || (d.opensAt && (!TIME.test(d.opensAt) || !TIME.test(d.closesAt) || d.opensAt >= d.closesAt))) {
              setError(t('admin.stores.hoursInvalid', { day: t(`admin.stores.days.${DAY_KEYS[d.day - 1] ?? 'mon'}`) }));
              return;
            }
          }
          setError(null);
          action.mutate({ kind: 'hours', version: store.version,
            days: days.map((d) => ({ day: d.day, opensAt: d.opensAt || undefined, closesAt: d.closesAt || undefined })) }, {
            onSuccess: () => { setEdits({}); toast.success(t('admin.stores.hoursSaved')); },
            onError: (err) => setError(actionErrorMessage(t, err)),
          });
        }}>
        <div>
          <h2 id="store-hours" className="text-lg font-bold">{t('admin.stores.hours')}</h2>
          <p className="text-sm text-steel">{t('admin.stores.hoursIntro', { zone: t(`admin.stores.zones.${store.timeZone}` as never) })}</p>
        </div>
        <FormAlert message={error} />
        {/* relative: the sr-only labels are absolutely positioned and would otherwise escape the scroll box and widen the page. */}
        <div className="relative overflow-x-auto" tabIndex={0} role="region" aria-label={t('admin.stores.hours')}>
        <table className="w-full min-w-[30rem] max-w-xl text-sm">
          <caption className="sr-only">{t('admin.stores.hours')}</caption>
          <thead className="text-steel">
            <tr>
              <th scope="col" className="py-2 text-left font-semibold">{t('admin.stores.day')}</th>
              <th scope="col" className="py-2 text-left font-semibold">{t('admin.stores.opens')}</th>
              <th scope="col" className="py-2 text-left font-semibold">{t('admin.stores.closes')}</th>
              <th scope="col" className="py-2 text-left font-semibold"><span className="sr-only">{t('admin.actions')}</span></th>
            </tr>
          </thead>
          <tbody>
            {days.map((d) => {
              const name = t(`admin.stores.days.${DAY_KEYS[d.day - 1] ?? 'mon'}`);
              return (
                <tr key={d.day} className="border-t border-line">
                  <th scope="row" className="py-2 pr-3 text-left font-medium">{name}</th>
                  <td className="py-2 pr-3">
                    <input type="time" aria-label={t('admin.stores.opensOn', { day: name })} value={d.opensAt}
                      onChange={(ev) => set(d.day, { opensAt: ev.target.value })}
                      className="h-10 rounded-control border border-line bg-paper px-2" />
                  </td>
                  <td className="py-2 pr-3">
                    <input type="time" aria-label={t('admin.stores.closesOn', { day: name })} value={d.closesAt}
                      onChange={(ev) => set(d.day, { closesAt: ev.target.value })}
                      className="h-10 rounded-control border border-line bg-paper px-2" />
                  </td>
                  <td className="py-2">
                    {d.opensAt || d.closesAt ? (
                      <Button variant="ghost" size="sm" onClick={() => set(d.day, { opensAt: '', closesAt: '' })}>{t('admin.stores.markClosed')}</Button>
                    ) : <span className="text-steel">{t('admin.stores.closed')}</span>}
                  </td>
                </tr>
              );
            })}
          </tbody>
        </table>
        </div>
        <div className="flex justify-end">
          <Button type="submit" loading={action.isPending}>{t('admin.stores.saveHours')}</Button>
        </div>
      </form>
    </Panel>
  );
}

function Holidays({ store }: { store: AdminStore }) {
  const { t } = useTranslation();
  const action = useStoreAction(store.id);
  const [date, setDate] = useState('');
  const [note, setNote] = useState('');
  const [closed, setClosed] = useState(true);
  const [opensAt, setOpensAt] = useState('');
  const [closesAt, setClosesAt] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [removing, setRemoving] = useState<AdminStore['holidays'][number] | null>(null);
  return (
    <Panel className="grid gap-4 p-5">
      <div>
        <h2 className="text-lg font-bold">{t('admin.stores.holidays')}</h2>
        <p className="text-sm text-steel">{t('admin.stores.holidaysIntro')}</p>
      </div>
      {store.holidays.length === 0 ? (
        <p className="text-sm text-steel">{t('admin.stores.noHolidays')}</p>
      ) : (
        <ul className="divide-y divide-line rounded-card border border-line">
          {store.holidays.map((h) => (
            <li key={h.id} className="flex flex-wrap items-center justify-between gap-3 px-4 py-2 text-sm">
              <span><span className="font-semibold">{formatStoreDate(h.date)}</span> · {h.note}</span>
              <span className="flex items-center gap-3">
                {h.opensAt && h.closesAt ? `${formatStoreTime(h.opensAt)} – ${formatStoreTime(h.closesAt)}` : t('admin.stores.closed')}
                <IconButton label={t('admin.deleteNamed', { name: `${h.note} ${h.date}` })} disabled={action.isPending}
                  onClick={() => setRemoving(h)}>
                  <Trash2 className="size-4" aria-hidden="true" />
                </IconButton>
              </span>
            </li>
          ))}
        </ul>
      )}
      {removing && (
        <ConfirmDelete open body={t('admin.stores.holidayDelete', { name: `${removing.note} (${formatStoreDate(removing.date)})` })}
          pending={action.isPending} onClose={() => setRemoving(null)}
          onConfirm={() => action.mutate({ kind: 'removeHoliday', holidayId: removing.id }, {
            onSuccess: () => toast.success(t('admin.stores.holidayRemoved')),
            onError: (err) => toast.error(actionErrorMessage(t, err)),
            onSettled: () => setRemoving(null),
          })} />
      )}
      <form noValidate className="grid gap-4 rounded-card bg-offwhite p-4" aria-label={t('admin.stores.addHoliday')}
        onSubmit={(ev) => {
          ev.preventDefault();
          if (!date || !note.trim() || !PLAIN.test(note)) {
            setError(t('admin.stores.holidayInvalid'));
            return;
          }
          if (!closed && (!TIME.test(opensAt) || !TIME.test(closesAt) || opensAt >= closesAt)) {
            setError(t('admin.stores.holidayTimes'));
            return;
          }
          setError(null);
          action.mutate({ kind: 'addHoliday', input: { date, note: note.trim(), ...(closed ? {} : { opensAt, closesAt }) } }, {
            onSuccess: () => { toast.success(t('admin.stores.holidayAdded')); setDate(''); setNote(''); setOpensAt(''); setClosesAt(''); setClosed(true); },
            onError: (err) => setError(actionErrorMessage(t, err)),
          });
        }}>
        <FormAlert message={error} />
        <div className="grid gap-4 sm:grid-cols-2">
          <TextField label={t('admin.stores.date')} type="date" required value={date} onChange={(ev) => setDate(ev.target.value)} />
          <TextField label={t('admin.stores.note')} required maxLength={80} hint={t('admin.stores.noteHint')} value={note} onChange={(ev) => setNote(ev.target.value)} />
        </div>
        <Checkbox label={t('admin.stores.closedAllDay')} checked={closed} onChange={(ev) => setClosed(ev.target.checked)} />
        {!closed && (
          <div className="grid gap-4 sm:grid-cols-2">
            <TextField label={t('admin.stores.opens')} type="time" value={opensAt} onChange={(ev) => setOpensAt(ev.target.value)} />
            <TextField label={t('admin.stores.closes')} type="time" value={closesAt} onChange={(ev) => setClosesAt(ev.target.value)} />
          </div>
        )}
        <div className="flex justify-end">
          <Button type="submit" variant="secondary" loading={action.isPending}>{t('admin.stores.addHoliday')}</Button>
        </div>
      </form>
    </Panel>
  );
}

function Photos({ store }: { store: AdminStore }) {
  const { t } = useTranslation();
  const action = useStoreAction(store.id);
  const input = useRef<HTMLInputElement>(null);
  const [file, setFile] = useState<File | null>(null);
  const [alt, setAlt] = useState('');
  const [error, setError] = useState<string | null>(null);
  const full = store.images.length >= 4;
  return (
    <Panel className="grid gap-4 p-5">
      <div>
        <h2 className="text-lg font-bold">{t('admin.stores.photos')}</h2>
        <p className="text-sm text-steel">{t('admin.stores.photosIntro')}</p>
      </div>
      {store.images.length > 0 && (
        <ul className="grid gap-4 sm:grid-cols-2">
          {store.images.map((img) => <PhotoRow key={`${img.id}-${img.alt}`} storeId={store.id} image={img} />)}
        </ul>
      )}
      {full ? (
        <p className="text-sm text-steel">{t('admin.stores.photosFull')}</p>
      ) : (
        <form noValidate className="grid gap-4 rounded-card bg-offwhite p-4" aria-label={t('admin.stores.addPhoto')}
          onSubmit={(ev) => {
            ev.preventDefault();
            if (!file) { setError(t('admin.stores.choosePhoto')); return; }
            if (!alt.trim() || !PLAIN.test(alt)) { setError(t('admin.stores.altRequired')); return; }
            setError(null);
            action.mutate({ kind: 'addImage', file, alt: alt.trim() }, {
              onSuccess: () => { toast.success(t('admin.stores.photoAdded')); setFile(null); setAlt(''); },
              onError: (err) => setError(actionErrorMessage(t, err)),
            });
          }}>
          <FormAlert message={error} />
          <div className="flex flex-wrap items-center gap-3">
            <Button variant="secondary" icon={<ImagePlus className="size-4" aria-hidden="true" />} onClick={() => input.current?.click()}>
              {t('admin.stores.choosePhoto')}
            </Button>
            <span className="text-sm text-steel">{file ? file.name : t('admin.stores.photoHint')}</span>
            <input ref={input} type="file" accept="image/jpeg,image/png,image/webp" className="sr-only" tabIndex={-1}
              aria-label={t('admin.stores.choosePhoto')}
              onChange={(ev) => { setFile(ev.target.files?.[0] ?? null); ev.target.value = ''; }} />
          </div>
          <TextField label={t('admin.stores.alt')} required maxLength={200} hint={t('admin.stores.altHint')} value={alt} onChange={(ev) => setAlt(ev.target.value)} />
          <div className="flex justify-end">
            <Button type="submit" loading={action.isPending}>{t('admin.stores.upload')}</Button>
          </div>
        </form>
      )}
    </Panel>
  );
}

function PhotoRow({ storeId, image }: { storeId: number; image: AdminStore['images'][number] }) {
  const { t } = useTranslation();
  const action = useStoreAction(storeId);
  const [alt, setAlt] = useState(image.alt);
  const [removing, setRemoving] = useState(false);
  return (
    <li className="grid gap-2 rounded-card border border-line p-3">
      {removing && (
        <ConfirmDelete open body={t('admin.stores.photoDelete')} pending={action.isPending} onClose={() => setRemoving(false)}
          onConfirm={() => action.mutate({ kind: 'removeImage', imageId: image.id }, {
            onSuccess: () => toast.success(t('admin.stores.photoRemoved')),
            onError: (err) => toast.error(actionErrorMessage(t, err)),
            onSettled: () => setRemoving(false),
          })} />
      )}
      <img src={image.url} srcSet={image.srcSet} sizes="320px" alt={image.alt} width={image.width} height={image.height}
        className="aspect-[16/9] w-full rounded-control bg-offwhite object-cover" />
      <TextField label={t('admin.stores.alt')} maxLength={200} value={alt} onChange={(ev) => setAlt(ev.target.value)} />
      <div className="flex justify-between gap-2">
        <Button variant="ghost" size="sm" icon={<Trash2 className="size-4" aria-hidden="true" />} onClick={() => setRemoving(true)}>
          {t('admin.delete')}
        </Button>
        <Button variant="secondary" size="sm" disabled={!alt.trim() || alt === image.alt || !PLAIN.test(alt)}
          onClick={() => action.mutate({ kind: 'updateImage', imageId: image.id, alt: alt.trim() }, {
            onSuccess: () => toast.success(t('admin.stores.altSaved')),
            onError: (err) => toast.error(actionErrorMessage(t, err)),
          })}>
          {t('admin.stores.saveAlt')}
        </Button>
      </div>
    </li>
  );
}
