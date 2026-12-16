import { useState } from 'react';
import { useForm, useWatch } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { z } from 'zod';
import { useTranslation } from 'react-i18next';
import { MapPin, Pencil, Plus } from 'lucide-react';
import { Badge } from '@/components/ui/Badge';
import { Button, IconButton } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { Checkbox, SelectField, TextField } from '@/components/ui/Field';
import { EmptyState, Skeleton } from '@/components/ui/States';
import { toast } from '@/components/ui/toast-store';
import { useSession } from '@/features/auth/queries';
import { AdminPageHeader, FormAlert, LoadError, Panel } from '@/features/admin/components';
import { hasPermission } from '@/features/admin/nav';
import { actionErrorMessage, LOCATION_CODE, PROVINCES } from '@/features/admin/inventory/options';
import { useLocations, useSaveLocation } from '@/features/admin/inventory/queries';
import type { LocationType, LocationView } from '@/features/admin/inventory/types';
import { applyServerErrors } from '@/features/auth/formErrors';

export function LocationsPage() {
  const { t } = useTranslation();
  const { data: session } = useSession();
  const canManage = hasPermission(session?.user, 'warehouse.manage');
  const locations = useLocations();
  const [editing, setEditing] = useState<LocationView | 'new' | null>(null);

  return (
    <div className="grid gap-6 [&>*]:min-w-0">
      <AdminPageHeader
        title={t('admin.locations.title')}
        description={t('admin.locations.intro')}
        actions={canManage && (
          <Button icon={<Plus className="size-4" aria-hidden="true" />} onClick={() => setEditing('new')}>
            {t('admin.locations.add')}
          </Button>
        )}
      />
      <Panel>
        {locations.isPending ? (
          <div aria-busy="true" className="grid gap-2 p-4">
            {[0, 1, 2].map((n) => <Skeleton key={n} className="h-12 w-full" />)}
          </div>
        ) : locations.isError ? (
          <LoadError error={locations.error} onRetry={() => void locations.refetch()} />
        ) : locations.data.length === 0 ? (
          <EmptyState icon={<MapPin className="size-8" aria-hidden="true" />} title={t('admin.locations.empty')} />
        ) : (
          <div className="overflow-x-auto">
            <table className="w-full min-w-[44rem] text-left text-sm">
              <caption className="sr-only">{t('admin.locations.title')}</caption>
              <thead className="border-b border-line text-steel">
                <tr>
                  <th scope="col" className="px-4 py-3 font-semibold">{t('admin.locations.location')}</th>
                  <th scope="col" className="px-4 py-3 font-semibold">{t('admin.locations.type')}</th>
                  <th scope="col" className="px-4 py-3 font-semibold">{t('admin.locations.place')}</th>
                  <th scope="col" className="px-4 py-3 text-right font-semibold">{t('admin.stock.onHand')}</th>
                  <th scope="col" className="px-4 py-3 font-semibold">{t('admin.status')}</th>
                  {canManage && <th scope="col" className="px-4 py-3 text-right font-semibold">{t('admin.actions')}</th>}
                </tr>
              </thead>
              <tbody>
                {locations.data.map((l) => (
                  <tr key={l.id} className="border-b border-line last:border-0">
                    <td className="px-4 py-3">
                      <p className="font-semibold">{l.name}</p>
                      <p className="font-mono text-steel">{l.code}</p>
                    </td>
                    <td className="px-4 py-3">
                      {t(`admin.locationType.${l.type}`)}
                      {l.shipsOnline && <span className="block text-steel">{t('admin.locations.shipsOnline')}</span>}
                    </td>
                    <td className="px-4 py-3">{[l.city, l.province].filter(Boolean).join(', ') || '—'}</td>
                    <td className="px-4 py-3 text-right tabular-nums">
                      {l.onHand}
                      {l.reserved > 0 && <span className="block text-steel">{t('admin.stock.held', { count: l.reserved })}</span>}
                    </td>
                    <td className="px-4 py-3">
                      <Badge tone={l.active ? 'success' : 'neutral'}>{l.active ? t('admin.active') : t('admin.inactive')}</Badge>
                    </td>
                    {canManage && (
                      <td className="px-4 py-3">
                        <div className="flex justify-end">
                          <IconButton label={t('admin.editNamed', { name: l.name })} onClick={() => setEditing(l)}>
                            <Pencil className="size-4" aria-hidden="true" />
                          </IconButton>
                        </div>
                      </td>
                    )}
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </Panel>
      <Dialog open={editing !== null} onClose={() => setEditing(null)}
        title={editing === 'new' ? t('admin.locations.addTitle') : t('admin.locations.editTitle')}>
        {editing !== null && <LocationForm location={editing === 'new' ? undefined : editing} onDone={() => setEditing(null)} />}
      </Dialog>
    </div>
  );
}

function LocationForm({ location, onDone }: { location: LocationView | undefined; onDone: () => void }) {
  const { t } = useTranslation();
  const save = useSaveLocation();
  const [formError, setFormError] = useState<string | null>(null);
  const schema = z.object({
    code: z.string().trim().min(1, t('auth.required')).max(20).regex(LOCATION_CODE, t('admin.locations.codeInvalid')),
    name: z.string().trim().min(1, t('auth.required')).max(120),
    type: z.enum(['WAREHOUSE', 'STORE']),
    shipsOnline: z.boolean(),
    city: z.string().trim().max(80),
    province: z.string(),
    active: z.boolean(),
  });
  type Values = z.infer<typeof schema>;
  const { register, handleSubmit, formState, setError, control } = useForm<Values>({
    resolver: zodResolver(schema),
    defaultValues: {
      code: location?.code ?? '',
      name: location?.name ?? '',
      type: location?.type ?? 'STORE',
      shipsOnline: location?.shipsOnline ?? false,
      city: location?.city ?? '',
      province: location?.province ?? '',
      active: location?.active ?? true,
    },
  });
  const e = formState.errors;
  const active = useWatch({ control, name: 'active' });
  const onSubmit = handleSubmit(async (values) => {
    setFormError(null);
    try {
      await save.mutateAsync({ id: location?.id, input: { ...values, code: values.code.toUpperCase(), version: location?.version } });
      toast.success(t('admin.locations.saved', { name: values.name }));
      onDone();
    } catch (error) {
      const message = applyServerErrors(t, error, setError, ['code', 'name', 'shipsOnline']);
      setFormError(message === null ? null : actionErrorMessage(t, error));
    }
  });
  return (
    <form noValidate onSubmit={onSubmit} className="grid gap-4">
      <FormAlert message={formError} />
      <div className="grid gap-4 sm:grid-cols-2">
        <TextField label={t('admin.locations.code')} required readOnly={location !== undefined}
          hint={location ? t('admin.locations.codeFixed') : t('admin.locations.codeHint')} error={e.code?.message}
          className="uppercase read-only:bg-offwhite" {...register('code')} />
        <SelectField label={t('admin.locations.type')} required {...register('type')}
          options={(['WAREHOUSE', 'STORE'] as LocationType[]).map((v) => ({ value: v, label: t(`admin.locationType.${v}`) }))} />
      </div>
      <TextField label={t('admin.locations.name')} required error={e.name?.message} {...register('name')} />
      <div className="grid gap-4 sm:grid-cols-2">
        <TextField label={t('admin.locations.city')} hint={t('admin.optional')} error={e.city?.message} {...register('city')} />
        <SelectField label={t('admin.locations.province')} {...register('province')}
          options={[{ value: '', label: t('admin.choose') }, ...PROVINCES.map((p) => ({ value: p, label: p }))]} />
      </div>
      <Checkbox label={t('admin.locations.shipsOnlineLabel')} disabled={!active} {...register('shipsOnline')} />
      {e.shipsOnline?.message && <p className="text-sm text-brick">{e.shipsOnline.message}</p>}
      <Checkbox label={t('admin.locations.activeLabel')} {...register('active')} />
      <p className="text-sm text-steel">{t('admin.locations.deactivateRule')}</p>
      <div className="flex justify-end gap-3">
        <Button variant="ghost" onClick={onDone}>{t('common.cancel')}</Button>
        <Button type="submit" loading={save.isPending}>{t('admin.save')}</Button>
      </div>
    </form>
  );
}
