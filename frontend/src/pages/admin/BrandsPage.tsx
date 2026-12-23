import { useState } from 'react';
import { useSearchParams } from 'react-router';
import { useForm, useWatch } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { z } from 'zod';
import { useTranslation } from 'react-i18next';
import { Pencil, Plus, Search, Tags, Trash2 } from 'lucide-react';
import { Badge } from '@/components/ui/Badge';
import { Button, IconButton } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { Checkbox, TextAreaField, TextField } from '@/components/ui/Field';
import { EmptyState, Skeleton } from '@/components/ui/States';
import { toast } from '@/components/ui/toast-store';
import { AdminPageHeader, FormAlert, LoadError, Pagination, Panel } from '@/features/admin/components';
import { formatDateTime, saveErrorMessage, slugify, SLUG_PATTERN } from '@/features/admin/format';
import { useAdminBrands, useDeleteBrand, useSaveBrand } from '@/features/admin/queries';
import { useBrandLogo } from '@/features/admin/productQueries';
import { IMAGE_RULES, precheckImage } from '@/features/admin/products/options';
import type { AdminBrand } from '@/features/admin/types';
import { applyServerErrors } from '@/features/auth/formErrors';

export function BrandsPage() {
  const { t } = useTranslation();
  const [params, setParams] = useSearchParams();
  const q = params.get('q') ?? '';
  const page = Math.max(1, Number(params.get('page')) || 1);
  const brands = useAdminBrands(q, page);
  const [editing, setEditing] = useState<AdminBrand | 'new' | null>(null);
  const [deleting, setDeleting] = useState<AdminBrand | null>(null);
  const [search, setSearch] = useState(q);

  const setPage = (next: number) => {
    const copy = new URLSearchParams(params);
    copy.set('page', String(next));
    setParams(copy);
  };

  return (
    <div className="grid gap-6 [&>*]:min-w-0">
      <AdminPageHeader
        title={t('admin.brands.title')}
        description={t('admin.brands.intro')}
        actions={
          <Button icon={<Plus className="size-4" aria-hidden="true" />} onClick={() => setEditing('new')}>
            {t('admin.brands.add')}
          </Button>
        }
      />

      <Panel>
        <form
          role="search"
          className="flex flex-wrap items-end gap-3 border-b border-line p-4"
          onSubmit={(event) => {
            event.preventDefault();
            setParams(search.trim() ? { q: search.trim() } : {});
          }}
        >
          <div className="min-w-56 flex-1">
            <TextField label={t('admin.brands.search')} type="search" value={search} onChange={(e) => setSearch(e.target.value)} />
          </div>
          <Button type="submit" variant="secondary" icon={<Search className="size-4" aria-hidden="true" />}>
            {t('admin.search')}
          </Button>
        </form>

        {brands.isPending ? (
          <div aria-busy="true" className="grid gap-2 p-4">
            {[0, 1, 2, 3].map((n) => <Skeleton key={n} className="h-12 w-full" />)}
          </div>
        ) : brands.isError ? (
          <LoadError error={brands.error} onRetry={() => void brands.refetch()} />
        ) : brands.data.items.length === 0 ? (
          <EmptyState
            icon={<Tags className="size-8" aria-hidden="true" />}
            title={q ? t('admin.brands.noMatch') : t('admin.brands.empty')}
          />
        ) : (
          <div className="overflow-x-auto">
            <table className="w-full min-w-[44rem] text-left">
              <caption className="sr-only">{t('admin.brands.title')}</caption>
              <thead className="border-b border-line text-sm text-steel">
                <tr>
                  <th scope="col" className="px-4 py-3 font-semibold">{t('admin.brands.name')}</th>
                  <th scope="col" className="px-4 py-3 font-semibold">{t('admin.brands.products')}</th>
                  <th scope="col" className="px-4 py-3 font-semibold">{t('admin.status')}</th>
                  <th scope="col" className="px-4 py-3 font-semibold">{t('admin.updated')}</th>
                  <th scope="col" className="px-4 py-3 text-right font-semibold">{t('admin.actions')}</th>
                </tr>
              </thead>
              <tbody>
                {brands.data.items.map((brand) => (
                  <tr key={brand.id} className="border-b border-line last:border-0">
                    <td className="px-4 py-3">
                      <p className="font-semibold">{brand.name}</p>
                      <p className="text-sm text-steel">/brands/{brand.slug}</p>
                    </td>
                    <td className="px-4 py-3 text-sm">
                      {t('admin.brands.productCount', { live: brand.liveProductCount, total: brand.productCount })}
                    </td>
                    <td className="px-4 py-3">
                      <div className="flex flex-wrap gap-2">
                        <Badge tone={brand.active ? 'success' : 'neutral'}>
                          {brand.active ? t('admin.active') : t('admin.inactive')}
                        </Badge>
                        {brand.featured && <Badge tone="accent">{t('admin.featured')}</Badge>}
                      </div>
                    </td>
                    <td className="px-4 py-3 text-sm text-steel">{formatDateTime(brand.updatedAt)}</td>
                    <td className="px-4 py-3">
                      <div className="flex justify-end gap-1">
                        <IconButton label={t('admin.editNamed', { name: brand.name })} onClick={() => setEditing(brand)}>
                          <Pencil className="size-4" aria-hidden="true" />
                        </IconButton>
                        {brand.productCount === 0 && (
                          <IconButton label={t('admin.deleteNamed', { name: brand.name })} onClick={() => setDeleting(brand)}>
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
      {brands.data && (
        <Pagination page={brands.data.page} pageSize={brands.data.pageSize} total={brands.data.total} onPage={setPage} />
      )}

      <Dialog
        open={editing !== null}
        onClose={() => setEditing(null)}
        title={editing === 'new' ? t('admin.brands.addTitle') : t('admin.brands.editTitle')}
      >
        {editing !== null && <BrandForm brand={editing === 'new' ? undefined : editing} onDone={() => setEditing(null)} />}
      </Dialog>
      <DeleteBrandDialog brand={deleting} onClose={() => setDeleting(null)} />
    </div>
  );
}

function BrandForm({ brand, onDone }: { brand: AdminBrand | undefined; onDone: () => void }) {
  const { t } = useTranslation();
  const save = useSaveBrand();
  const [formError, setFormError] = useState<string | null>(null);
  // While creating, the web address follows the name until the admin edits it.
  const [slugTouched, setSlugTouched] = useState(brand !== undefined);
  const schema = z.object({
    name: z.string().trim().min(1, t('auth.required')).max(120),
    slug: z.string().trim().min(1, t('auth.required')).max(80).regex(SLUG_PATTERN, t('admin.slugInvalid')),
    description: z.string().trim().max(1000),
    featured: z.boolean(),
    active: z.boolean(),
  });
  type Values = z.infer<typeof schema>;
  const { register, handleSubmit, formState, setError, setValue, control } = useForm<Values>({
    resolver: zodResolver(schema),
    defaultValues: {
      name: brand?.name ?? '',
      slug: brand?.slug ?? '',
      description: brand?.description ?? '',
      featured: brand?.featured ?? false,
      active: brand?.active ?? true,
    },
  });
  const e = formState.errors;
  const active = useWatch({ control, name: 'active' });
  const nameField = register('name');
  const slugField = register('slug');

  const onSubmit = handleSubmit(async (values) => {
    setFormError(null);
    try {
      await save.mutateAsync({ id: brand?.id, input: { ...values, version: brand?.version } });
      toast.success(t('admin.brands.saved', { name: values.name }));
      onDone();
    } catch (error) {
      const fieldMessage = applyServerErrors(t, error, setError, ['name', 'slug', 'description']);
      setFormError(fieldMessage === null ? null : saveErrorMessage(t, error));
    }
  });

  return (
    <div className="grid gap-4">
    <form noValidate onSubmit={onSubmit} className="grid gap-4">
      <FormAlert message={formError} />
      <TextField
        label={t('admin.brands.name')}
        required
        error={e.name?.message}
        {...nameField}
        onChange={(event) => {
          void nameField.onChange(event);
          if (!slugTouched) setValue('slug', slugify(event.target.value));
        }}
      />
      <TextField
        label={t('admin.slug')}
        hint={t('admin.brands.slugHint')}
        required
        error={e.slug?.message}
        {...slugField}
        onChange={(event) => {
          setSlugTouched(true);
          void slugField.onChange(event);
        }}
      />
      <TextAreaField label={t('admin.description')} rows={3} error={e.description?.message} {...register('description')} />
      <Checkbox label={t('admin.brands.featuredLabel')} {...register('featured')} />
      <Checkbox label={t('admin.brands.activeLabel')} {...register('active')} />
      {brand && !active && brand.liveProductCount > 0 && (
        <p className="rounded-control bg-curb-soft p-3 text-sm" role="status">
          {t('admin.brands.deactivateWarning', { count: brand.liveProductCount })}
        </p>
      )}
      <div className="flex flex-wrap gap-3 pt-2">
        <Button type="submit" loading={save.isPending}>{t('admin.save')}</Button>
        <Button variant="ghost" onClick={onDone}>{t('common.cancel')}</Button>
      </div>
    </form>
      {brand && <BrandLogoSection brand={brand} />}
    </div>
  );
}

/** Logo upload. A note on where the permission to use the logo comes from is required. */
function BrandLogoSection({ brand }: { brand: AdminBrand }) {
  const { t } = useTranslation();
  const logo = useBrandLogo();
  const [current, setCurrent] = useState(brand.logo);
  const [file, setFile] = useState<File | null>(null);
  const [permission, setPermission] = useState(brand.logo?.permission ?? '');
  const [error, setError] = useState<string | null>(null);
  const [asking, setAsking] = useState(false);
  const permissionError = file && !permission.trim() ? t('admin.brands.logoPermissionRequired') : undefined;

  const upload = () => {
    if (!file || !permission.trim()) return;
    setError(null);
    logo.mutate({ brandId: brand.id, file, permission: permission.trim() }, {
      onSuccess: (saved) => { setCurrent(saved.logo); setFile(null); toast.success(t('admin.brands.logoSaved')); },
      onError: (e) => setError(saveErrorMessage(t, e)),
    });
  };

  return (
    <section className="grid gap-3 border-t border-line pt-4" aria-label={t('admin.brands.logo')}>
      <h3 className="text-sm font-semibold">{t('admin.brands.logo')}</h3>
      <FormAlert message={error} />
      {current ? (
        <div className="flex flex-wrap items-center gap-3">
          <img src={current.url} alt={t('admin.brands.logoAlt', { name: brand.name })} className="h-16 w-auto max-w-40 rounded-control bg-offwhite object-contain p-2" />
          {asking ? (
            <div role="group" aria-label={t('admin.brands.logoRemove')} className="flex flex-wrap items-center gap-2">
              <p className="text-sm">{t('admin.brands.logoRemoveAsk')}</p>
              <Button variant="danger" size="sm" autoFocus loading={logo.isPending && !file} onClick={() =>
                logo.mutate({ brandId: brand.id }, {
                  onSuccess: () => { setCurrent(undefined); toast.success(t('admin.brands.logoRemoved')); },
                  onError: (e) => setError(saveErrorMessage(t, e)),
                  onSettled: () => setAsking(false),
                })}>
                {t('admin.brands.logoRemoveYes')}
              </Button>
              <Button variant="ghost" size="sm" onClick={() => setAsking(false)}>{t('common.cancel')}</Button>
            </div>
          ) : (
            <Button variant="ghost" size="sm" onClick={() => setAsking(true)}>{t('admin.brands.logoRemove')}</Button>
          )}
        </div>
      ) : (
        <p className="text-sm text-steel">{t('admin.brands.noLogo')}</p>
      )}
      <label className="grid gap-1.5 text-sm font-semibold">
        {current ? t('admin.brands.logoReplace') : t('admin.brands.logoChoose')}
        <input type="file" accept={IMAGE_RULES.types.join(',')} className="text-sm font-normal"
          onChange={(e) => {
            const chosen = e.target.files?.[0] ?? null;
            const problem = chosen ? precheckImage(chosen) : null;
            if (problem) { setError(t(problem)); e.target.value = ''; setFile(null); return; }
            setError(null);
            setFile(chosen);
          }} />
      </label>
      <p className="text-sm text-steel">{t('admin.brands.logoRules')}</p>
      <TextField label={t('admin.brands.logoPermission')} hint={t('admin.brands.logoPermissionHint')} maxLength={300}
        required={file !== null} error={permissionError} value={permission} onChange={(e) => setPermission(e.target.value)} />
      {file && (
        <div><Button variant="secondary" loading={logo.isPending} disabled={!permission.trim()} onClick={upload}>
          {t('admin.brands.logoUpload')}
        </Button></div>
      )}
    </section>
  );
}

function DeleteBrandDialog({ brand, onClose }: { brand: AdminBrand | null; onClose: () => void }) {
  const { t } = useTranslation();
  const remove = useDeleteBrand();
  return (
    <Dialog
      open={brand !== null}
      onClose={onClose}
      title={t('admin.brands.deleteTitle')}
      description={brand ? t('admin.brands.deleteBody', { name: brand.name }) : undefined}
      footer={
        <div className="flex flex-wrap justify-end gap-3">
          <Button variant="ghost" onClick={onClose}>{t('common.cancel')}</Button>
          <Button
            variant="danger"
            loading={remove.isPending}
            onClick={() =>
              brand &&
              remove.mutate(brand, {
                onSuccess: () => {
                  toast.success(t('admin.brands.deleted', { name: brand.name }));
                  onClose();
                },
                onError: (error) => toast.error(saveErrorMessage(t, error)),
              })
            }
          >
            {t('admin.delete')}
          </Button>
        </div>
      }
    >
      <p className="text-sm text-steel">{t('admin.cannotUndo')}</p>
    </Dialog>
  );
}
