import { useState } from 'react';
import { useForm, useWatch } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { z } from 'zod';
import { useTranslation } from 'react-i18next';
import { ArrowDown, ArrowUp, ChevronDown, ChevronRight, FolderTree, Pencil, Plus, Trash2 } from 'lucide-react';
import { Badge } from '@/components/ui/Badge';
import { Button, IconButton } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { Checkbox, SelectField, TextAreaField, TextField } from '@/components/ui/Field';
import { EmptyState, Skeleton } from '@/components/ui/States';
import { toast } from '@/components/ui/toast-store';
import { AdminPageHeader, FormAlert, FrenchFields, LoadError, Panel } from '@/features/admin/components';
import { saveErrorMessage, slugify, SLUG_PATTERN } from '@/features/admin/format';
import { useAdminCategories, useDeleteCategory, useMoveCategory, useSaveCategory } from '@/features/admin/queries';
import type { AdminCategory } from '@/features/admin/types';
import { applyServerErrors } from '@/features/auth/formErrors';
import { cn } from '@/lib/cn';

type Editing = { category: AdminCategory } | { parentId: number | null } | null;

export function CategoriesPage() {
  const { t } = useTranslation();
  const categories = useAdminCategories();
  const move = useMoveCategory();
  const [editing, setEditing] = useState<Editing>(null);
  const [deleting, setDeleting] = useState<AdminCategory | null>(null);
  // Departments start folded so the tree stays short; adding a sub-category opens its department.
  const [open, setOpen] = useState<ReadonlySet<number>>(new Set());
  const toggle = (id: number, value?: boolean) => setOpen((current) => {
    const next = new Set(current);
    if (value ?? !next.has(id)) next.add(id);
    else next.delete(id);
    return next;
  });

  const all = categories.data ?? [];
  const departments = all.filter((c) => c.parentId === undefined);
  const childrenOf = (id: number) => all.filter((c) => c.parentId === id);

  const onMove = (category: AdminCategory, direction: 'UP' | 'DOWN') =>
    move.mutate(
      { id: category.id, direction },
      {
        onSuccess: () => toast.success(t(direction === 'UP' ? 'admin.categories.movedUp' : 'admin.categories.movedDown',
          { name: category.name })),
        onError: (error) => toast.error(saveErrorMessage(t, error)),
      },
    );

  const row = (category: AdminCategory, index: number, siblings: AdminCategory[], depth: 0 | 1) => (
    <li key={category.id} className={cn('flex flex-wrap items-center gap-3 border-b border-line py-3 pr-4 last:border-0',
      depth === 0 ? 'pl-4' : 'pl-10 bg-offwhite/40')}>
      <div className="flex min-w-0 flex-1 basis-full items-start gap-2 sm:basis-48">
        {depth === 0 && category.childCount > 0 && (
          <IconButton
            label={t(open.has(category.id) ? 'admin.categories.hideSubs' : 'admin.categories.showSubs',
              { name: category.name, count: category.childCount })}
            aria-expanded={open.has(category.id)}
            aria-controls={`subs-${category.id}`}
            className="-ml-2 shrink-0"
            onClick={() => toggle(category.id)}
          >
            {open.has(category.id)
              ? <ChevronDown className="size-5" aria-hidden="true" />
              : <ChevronRight className="size-5" aria-hidden="true" />}
          </IconButton>
        )}
        <div className="min-w-0">
          <p className={cn('font-semibold', depth === 0 && 'text-lg')}>{category.name}</p>
          <p className="truncate text-sm text-steel">
            /{category.path}
            {depth === 0 && category.childCount > 0 && ` · ${t('admin.categories.subCount', { count: category.childCount })}`}
          </p>
        </div>
      </div>
      <p className="text-sm text-steel sm:w-28">{t('admin.categories.productCount', { count: category.productCount })}</p>
      <div className="flex flex-wrap gap-2 sm:w-40">
        <Badge tone={category.active ? 'success' : 'neutral'}>{category.active ? t('admin.active') : t('admin.inactive')}</Badge>
        {category.featured && <Badge tone="accent">{t('admin.featured')}</Badge>}
      </div>
      <div className="flex gap-1">
        <IconButton label={t('admin.categories.moveUp', { name: category.name })} disabled={index === 0 || move.isPending}
          onClick={() => onMove(category, 'UP')}>
          <ArrowUp className="size-4" aria-hidden="true" />
        </IconButton>
        <IconButton label={t('admin.categories.moveDown', { name: category.name })}
          disabled={index === siblings.length - 1 || move.isPending} onClick={() => onMove(category, 'DOWN')}>
          <ArrowDown className="size-4" aria-hidden="true" />
        </IconButton>
        {depth === 0 && (
          <IconButton label={t('admin.categories.addSubNamed', { name: category.name })}
            onClick={() => {
              toggle(category.id, true);
              setEditing({ parentId: category.id });
            }}>
            <Plus className="size-4" aria-hidden="true" />
          </IconButton>
        )}
        <IconButton label={t('admin.editNamed', { name: category.name })} onClick={() => setEditing({ category })}>
          <Pencil className="size-4" aria-hidden="true" />
        </IconButton>
        {category.childCount === 0 && category.productCount === 0 && (
          <IconButton label={t('admin.deleteNamed', { name: category.name })} onClick={() => setDeleting(category)}>
            <Trash2 className="size-4" aria-hidden="true" />
          </IconButton>
        )}
      </div>
    </li>
  );

  return (
    <div className="grid gap-6 [&>*]:min-w-0">
      <AdminPageHeader
        title={t('admin.categories.title')}
        description={t('admin.categories.intro')}
        actions={
          <Button icon={<Plus className="size-4" aria-hidden="true" />} onClick={() => setEditing({ parentId: null })}>
            {t('admin.categories.addDepartment')}
          </Button>
        }
      />
      <Panel>
        {categories.isPending ? (
          <div aria-busy="true" className="grid gap-2 p-4">
            {[0, 1, 2, 3, 4].map((n) => <Skeleton key={n} className="h-12 w-full" />)}
          </div>
        ) : categories.isError ? (
          <LoadError error={categories.error} onRetry={() => void categories.refetch()} />
        ) : departments.length === 0 ? (
          <EmptyState icon={<FolderTree className="size-8" aria-hidden="true" />} title={t('admin.categories.empty')} />
        ) : (
          <ul aria-label={t('admin.categories.title')}>
            {departments.map((dept, index) => {
              const subs = childrenOf(dept.id);
              return (
                <li key={dept.id} className="border-b border-line last:border-0">
                  <ul>
                    {row(dept, index, departments, 0)}
                    {subs.length > 0 && open.has(dept.id) && (
                      <li>
                        <ul id={`subs-${dept.id}`} aria-label={t('admin.categories.subsOf', { name: dept.name })}
                          className="border-t border-line">
                          {subs.map((sub, i) => row(sub, i, subs, 1))}
                        </ul>
                      </li>
                    )}
                  </ul>
                </li>
              );
            })}
          </ul>
        )}
      </Panel>

      <Dialog
        open={editing !== null}
        onClose={() => setEditing(null)}
        title={editing && 'category' in editing ? t('admin.categories.editTitle')
          : editing?.parentId ? t('admin.categories.addSubTitle') : t('admin.categories.addDepartmentTitle')}
      >
        {editing !== null && (
          <CategoryForm
            category={'category' in editing ? editing.category : undefined}
            parentId={'category' in editing ? (editing.category.parentId ?? null) : editing.parentId}
            departments={departments}
            onDone={() => setEditing(null)}
          />
        )}
      </Dialog>
      <DeleteCategoryDialog category={deleting} onClose={() => setDeleting(null)} />
    </div>
  );
}

function CategoryForm({ category, parentId, departments, onDone }: {
  category: AdminCategory | undefined;
  parentId: number | null;
  departments: AdminCategory[];
  onDone: () => void;
}) {
  const { t } = useTranslation();
  const save = useSaveCategory();
  const [formError, setFormError] = useState<string | null>(null);
  const [slugTouched, setSlugTouched] = useState(category !== undefined);
  const schema = z.object({
    name: z.string().trim().min(1, t('auth.required')).max(120),
    slug: z.string().trim().min(1, t('auth.required')).max(80).regex(SLUG_PATTERN, t('admin.slugInvalid')),
    parentId: z.string(),
    description: z.string().trim().max(1000),
    nameFr: z.string().trim().max(120),
    descriptionFr: z.string().trim().max(1000),
    featured: z.boolean(),
    active: z.boolean(),
  });
  type Values = z.infer<typeof schema>;
  const { register, handleSubmit, formState, setError, setValue, control } = useForm<Values>({
    resolver: zodResolver(schema),
    defaultValues: {
      name: category?.name ?? '',
      slug: category?.slug ?? '',
      parentId: parentId === null ? '' : String(parentId),
      description: category?.description ?? '',
      nameFr: category?.nameFr ?? '',
      descriptionFr: category?.descriptionFr ?? '',
      featured: category?.featured ?? false,
      active: category?.active ?? true,
    },
  });
  const e = formState.errors;
  const nameField = register('name');
  const slugField = register('slug');
  const parentValue = useWatch({ control, name: 'parentId' });
  const slugValue = useWatch({ control, name: 'slug' });
  const parent = departments.find((d) => String(d.id) === parentValue);
  const hasChildren = (category?.childCount ?? 0) > 0;
  const parentOptions = [
    { value: '', label: t('admin.categories.noParent') },
    ...departments.filter((d) => d.id !== category?.id).map((d) => ({ value: String(d.id), label: d.name })),
  ];

  const onSubmit = handleSubmit(async (values) => {
    setFormError(null);
    try {
      await save.mutateAsync({
        id: category?.id,
        input: {
          name: values.name,
          slug: values.slug,
          parentId: values.parentId === '' ? null : Number(values.parentId),
          description: values.description,
          nameFr: values.nameFr || undefined,
          descriptionFr: values.descriptionFr || undefined,
          featured: values.featured,
          active: values.active,
          version: category?.version,
        },
      });
      toast.success(t('admin.categories.saved', { name: values.name }));
      onDone();
    } catch (error) {
      const fieldMessage = applyServerErrors(t, error, setError, ['name', 'slug', 'parentId', 'description']);
      setFormError(fieldMessage === null ? null : saveErrorMessage(t, error));
    }
  });

  return (
    <form noValidate onSubmit={onSubmit} className="grid gap-4">
      <FormAlert message={formError} />
      <TextField
        label={t('admin.categories.name')}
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
        hint={t('admin.categories.slugHint', { path: `/${parent ? `${parent.path}/` : ''}${slugValue || '…'}` })}
        required
        error={e.slug?.message}
        {...slugField}
        onChange={(event) => {
          setSlugTouched(true);
          void slugField.onChange(event);
        }}
      />
      {hasChildren ? (
        // A department with sub-categories stays a department (two levels only).
        <p className="text-sm text-steel">{t('admin.categories.parentLocked')}</p>
      ) : (
        <SelectField
          label={t('admin.categories.parent')}
          options={parentOptions}
          hint={t('admin.categories.parentHint')}
          error={e.parentId?.message}
          {...register('parentId')}
        />
      )}
      <TextAreaField label={t('admin.description')} rows={3} error={e.description?.message} {...register('description')} />
      <FrenchFields>
        <TextField lang="fr" label={t('admin.french.field', { label: t('admin.categories.name') })} maxLength={120}
          error={e.nameFr?.message} {...register('nameFr')} />
        <TextAreaField lang="fr" label={t('admin.french.field', { label: t('admin.description') })} rows={3}
          error={e.descriptionFr?.message} {...register('descriptionFr')} />
      </FrenchFields>
      <Checkbox label={t('admin.categories.featuredLabel')} {...register('featured')} />
      <Checkbox label={t('admin.categories.activeLabel')} {...register('active')} />
      <div className="flex flex-wrap gap-3 pt-2">
        <Button type="submit" loading={save.isPending}>{t('admin.save')}</Button>
        <Button variant="ghost" onClick={onDone}>{t('common.cancel')}</Button>
      </div>
    </form>
  );
}

function DeleteCategoryDialog({ category, onClose }: { category: AdminCategory | null; onClose: () => void }) {
  const { t } = useTranslation();
  const remove = useDeleteCategory();
  return (
    <Dialog
      open={category !== null}
      onClose={onClose}
      title={t('admin.categories.deleteTitle')}
      description={category ? t('admin.categories.deleteBody', { path: category.path }) : undefined}
      footer={
        <div className="flex flex-wrap justify-end gap-3">
          <Button variant="ghost" onClick={onClose}>{t('common.cancel')}</Button>
          <Button
            variant="danger"
            loading={remove.isPending}
            onClick={() =>
              category &&
              remove.mutate(category, {
                onSuccess: () => {
                  toast.success(t('admin.categories.deleted', { name: category.name }));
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
