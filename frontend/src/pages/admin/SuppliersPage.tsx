import { useState } from 'react';
import { useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { z } from 'zod';
import { useTranslation } from 'react-i18next';
import { Factory, Pencil, Plus, Trash2 } from 'lucide-react';
import { Badge } from '@/components/ui/Badge';
import { Button, IconButton } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { Checkbox, TextAreaField, TextField } from '@/components/ui/Field';
import { EmptyState, Skeleton } from '@/components/ui/States';
import { toast } from '@/components/ui/toast-store';
import { AdminPageHeader, FormAlert, LoadError, Panel } from '@/features/admin/components';
import { actionErrorMessage } from '@/features/admin/inventory/options';
import { useDeleteSupplier, useSaveSupplier, useSuppliers } from '@/features/admin/inventory/queries';
import type { SupplierView } from '@/features/admin/inventory/types';
import { applyServerErrors } from '@/features/auth/formErrors';

export function SuppliersPage() {
  const { t } = useTranslation();
  const suppliers = useSuppliers();
  const [editing, setEditing] = useState<SupplierView | 'new' | null>(null);
  const [deleting, setDeleting] = useState<SupplierView | null>(null);

  return (
    <div className="grid gap-6 [&>*]:min-w-0">
      <AdminPageHeader
        title={t('admin.suppliers.title')}
        description={t('admin.suppliers.intro')}
        actions={
          <Button icon={<Plus className="size-4" aria-hidden="true" />} onClick={() => setEditing('new')}>
            {t('admin.suppliers.add')}
          </Button>
        }
      />
      <Panel>
        {suppliers.isPending ? (
          <div aria-busy="true" className="grid gap-2 p-4">
            {[0, 1, 2].map((n) => <Skeleton key={n} className="h-12 w-full" />)}
          </div>
        ) : suppliers.isError ? (
          <LoadError error={suppliers.error} onRetry={() => void suppliers.refetch()} />
        ) : suppliers.data.length === 0 ? (
          <EmptyState icon={<Factory className="size-8" aria-hidden="true" />} title={t('admin.suppliers.empty')} />
        ) : (
          <div className="overflow-x-auto">
            <table className="w-full min-w-[44rem] text-left text-sm">
              <caption className="sr-only">{t('admin.suppliers.title')}</caption>
              <thead className="border-b border-line text-steel">
                <tr>
                  <th scope="col" className="px-4 py-3 font-semibold">{t('admin.suppliers.name')}</th>
                  <th scope="col" className="px-4 py-3 font-semibold">{t('admin.suppliers.contact')}</th>
                  <th scope="col" className="px-4 py-3 font-semibold">{t('admin.suppliers.leadTime')}</th>
                  <th scope="col" className="px-4 py-3 font-semibold">{t('admin.suppliers.orders')}</th>
                  <th scope="col" className="px-4 py-3 font-semibold">{t('admin.status')}</th>
                  <th scope="col" className="px-4 py-3 text-right font-semibold">{t('admin.actions')}</th>
                </tr>
              </thead>
              <tbody>
                {suppliers.data.map((s) => (
                  <tr key={s.id} className="border-b border-line last:border-0">
                    <td className="px-4 py-3 font-semibold">{s.name}</td>
                    <td className="px-4 py-3">
                      {s.contactName && <p>{s.contactName}</p>}
                      {s.email && <p className="text-steel">{s.email}</p>}
                      {s.phone && <p className="text-steel">{s.phone}</p>}
                      {!s.contactName && !s.email && !s.phone && '—'}
                    </td>
                    <td className="px-4 py-3">{s.leadTimeDays === undefined ? '—' : t('admin.suppliers.days', { count: s.leadTimeDays })}</td>
                    <td className="px-4 py-3">{t('admin.suppliers.orderCount', { open: s.openOrders, total: s.orders })}</td>
                    <td className="px-4 py-3">
                      <Badge tone={s.active ? 'success' : 'neutral'}>{s.active ? t('admin.active') : t('admin.inactive')}</Badge>
                    </td>
                    <td className="px-4 py-3">
                      <div className="flex justify-end gap-1">
                        <IconButton label={t('admin.editNamed', { name: s.name })} onClick={() => setEditing(s)}>
                          <Pencil className="size-4" aria-hidden="true" />
                        </IconButton>
                        {s.orders === 0 && (
                          <IconButton label={t('admin.deleteNamed', { name: s.name })} onClick={() => setDeleting(s)}>
                            <Trash2 className="size-4" aria-hidden="true" />
                          </IconButton>
                        )}
                      </div>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </Panel>
      <Dialog open={editing !== null} onClose={() => setEditing(null)}
        title={editing === 'new' ? t('admin.suppliers.addTitle') : t('admin.suppliers.editTitle')}>
        {editing !== null && <SupplierForm supplier={editing === 'new' ? undefined : editing} onDone={() => setEditing(null)} />}
      </Dialog>
      <DeleteSupplier supplier={deleting} onClose={() => setDeleting(null)} />
    </div>
  );
}

function SupplierForm({ supplier, onDone }: { supplier: SupplierView | undefined; onDone: () => void }) {
  const { t } = useTranslation();
  const save = useSaveSupplier();
  const [formError, setFormError] = useState<string | null>(null);
  const schema = z.object({
    name: z.string().trim().min(1, t('auth.required')).max(120),
    contactName: z.string().trim().max(120),
    email: z.union([z.literal(''), z.string().trim().email(t('admin.suppliers.emailInvalid')).max(254)]),
    phone: z.string().trim().max(40),
    address: z.string().trim().max(300),
    leadTimeDays: z.string().trim().regex(/^$|^\d{1,3}$/, t('admin.suppliers.leadTimeInvalid'))
      .refine((v) => v === '' || Number(v) <= 365, t('admin.suppliers.leadTimeInvalid')),
    notes: z.string().trim().max(1000),
    active: z.boolean(),
  });
  type Values = z.infer<typeof schema>;
  const { register, handleSubmit, formState, setError } = useForm<Values>({
    resolver: zodResolver(schema),
    defaultValues: {
      name: supplier?.name ?? '',
      contactName: supplier?.contactName ?? '',
      email: supplier?.email ?? '',
      phone: supplier?.phone ?? '',
      address: supplier?.address ?? '',
      leadTimeDays: supplier?.leadTimeDays === undefined ? '' : String(supplier.leadTimeDays),
      notes: supplier?.notes ?? '',
      active: supplier?.active ?? true,
    },
  });
  const e = formState.errors;
  const onSubmit = handleSubmit(async (values) => {
    setFormError(null);
    try {
      await save.mutateAsync({ id: supplier?.id, input: {
        ...values, leadTimeDays: values.leadTimeDays === '' ? null : Number(values.leadTimeDays), version: supplier?.version } });
      toast.success(t('admin.suppliers.saved', { name: values.name }));
      onDone();
    } catch (error) {
      const message = applyServerErrors(t, error, setError, ['name', 'email']);
      setFormError(message === null ? null : actionErrorMessage(t, error));
    }
  });
  return (
    <form noValidate onSubmit={onSubmit} className="grid gap-4">
      <FormAlert message={formError} />
      <TextField label={t('admin.suppliers.name')} required error={e.name?.message} {...register('name')} />
      <div className="grid gap-4 sm:grid-cols-2">
        <TextField label={t('admin.suppliers.contactName')} hint={t('admin.optional')} error={e.contactName?.message} {...register('contactName')} />
        <TextField label={t('admin.suppliers.email')} hint={t('admin.optional')} type="email" error={e.email?.message} {...register('email')} />
        <TextField label={t('admin.suppliers.phone')} hint={t('admin.optional')} type="tel" error={e.phone?.message} {...register('phone')} />
        <TextField label={t('admin.suppliers.leadTimeDays')} hint={t('admin.optional')} inputMode="numeric"
          error={e.leadTimeDays?.message} {...register('leadTimeDays')} />
      </div>
      <TextAreaField label={t('admin.suppliers.address')} hint={t('admin.optional')} rows={2} error={e.address?.message} {...register('address')} />
      <TextAreaField label={t('admin.suppliers.notes')} hint={t('admin.optional')} rows={2} error={e.notes?.message} {...register('notes')} />
      <Checkbox label={t('admin.suppliers.activeLabel')} {...register('active')} />
      <div className="flex justify-end gap-3">
        <Button variant="ghost" onClick={onDone}>{t('common.cancel')}</Button>
        <Button type="submit" loading={save.isPending}>{t('admin.save')}</Button>
      </div>
    </form>
  );
}

function DeleteSupplier({ supplier, onClose }: { supplier: SupplierView | null; onClose: () => void }) {
  const { t } = useTranslation();
  const remove = useDeleteSupplier();
  const [error, setError] = useState<string | null>(null);
  return (
    <Dialog open={supplier !== null} onClose={() => { setError(null); onClose(); }}
      title={t('admin.suppliers.deleteTitle', { name: supplier?.name ?? '' })} description={t('admin.cannotUndo')}
      footer={
        <div className="flex justify-end gap-3">
          <Button variant="ghost" onClick={onClose}>{t('common.cancel')}</Button>
          <Button variant="danger" loading={remove.isPending} onClick={() => {
            if (!supplier) return;
            remove.mutate(supplier, {
              onSuccess: () => { toast.success(t('admin.suppliers.deleted', { name: supplier.name })); onClose(); },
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
