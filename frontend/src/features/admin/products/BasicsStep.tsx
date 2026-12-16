import { useState } from 'react';
import { useNavigate } from 'react-router';
import { useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { z } from 'zod';
import { useTranslation } from 'react-i18next';
import { Button } from '@/components/ui/Button';
import { SelectField, TextField } from '@/components/ui/Field';
import { toast } from '@/components/ui/toast-store';
import { applyServerErrors } from '@/features/auth/formErrors';
import { FormAlert } from '../components';
import { saveErrorMessage, SLUG_PATTERN } from '../format';
import { useBrandOptions, useCreateProduct, useProductAction } from '../productQueries';
import type { AdminProduct, AgeGroup, Gender, TaxCategory } from '../types';
import { AGE_GROUPS, GENDERS, newProductInput, TAX_CATEGORIES, toInput } from './options';

/** Step 1: name, brand, who it is for and how it is taxed. Saving the first time creates the draft. */
export function BasicsStep({ product, onNext }: { product: AdminProduct | undefined; onNext: () => void }) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const brands = useBrandOptions();
  const create = useCreateProduct();
  const action = useProductAction();
  const [formError, setFormError] = useState<string | null>(null);
  const schema = z.object({
    name: z.string().trim().min(1, t('auth.required')).max(160),
    slug: z.string().trim().max(160).refine((v) => v === '' || SLUG_PATTERN.test(v), t('admin.slugInvalid')),
    brandId: z.string().min(1, t('auth.required')),
    gender: z.enum(GENDERS as [Gender, ...Gender[]]),
    ageGroup: z.string(),
    taxCategory: z.enum(TAX_CATEGORIES as [TaxCategory, ...TaxCategory[]]),
  });
  type Values = z.infer<typeof schema>;
  const { register, handleSubmit, formState, setError } = useForm<Values>({
    resolver: zodResolver(schema),
    defaultValues: {
      name: product?.name ?? '',
      slug: product?.slug ?? '',
      brandId: product ? String(product.brandId) : '',
      gender: product?.gender ?? 'MEN',
      ageGroup: product?.ageGroup ?? '',
      taxCategory: product?.taxCategory ?? 'FOOTWEAR_ADULT',
    },
  });
  const e = formState.errors;

  const onSubmit = handleSubmit(async (values) => {
    setFormError(null);
    const basics = {
      name: values.name,
      brandId: Number(values.brandId),
      gender: values.gender,
      ageGroup: (values.ageGroup || null) as AgeGroup | null,
      taxCategory: values.taxCategory,
    };
    try {
      if (product) {
        await action.mutateAsync({ kind: 'update', id: product.id, input: { ...toInput(product), ...basics, slug: values.slug } });
        toast.success(t('admin.editor.saved'));
        onNext();
      } else {
        const created = await create.mutateAsync(newProductInput(basics));
        toast.success(t('admin.editor.created', { name: created.name }));
        void navigate(`/admin/products/${created.id}?step=details`, { replace: true });
      }
    } catch (error) {
      const fieldMessage = applyServerErrors(t, error, setError, ['name', 'slug', 'brandId', 'gender', 'ageGroup', 'taxCategory']);
      setFormError(fieldMessage === null ? null : saveErrorMessage(t, error));
    }
  });

  return (
    <form noValidate onSubmit={onSubmit} className="grid max-w-2xl gap-4">
      <StepHeading title={t('admin.editor.step.basics')} body={t('admin.editor.basicsIntro')} />
      <FormAlert message={formError} />
      <TextField label={t('admin.editor.name')} required error={e.name?.message} {...register('name')} />
      {product && (
        <TextField label={t('admin.slug')} hint={t('admin.editor.slugHint')} error={e.slug?.message} {...register('slug')} />
      )}
      <SelectField label={t('admin.products.brand')} required error={e.brandId?.message} {...register('brandId')}
        options={[{ value: '', label: t('admin.editor.chooseBrand') },
          ...(brands.data?.items ?? []).map((b) => ({ value: String(b.id), label: b.active ? b.name : `${b.name} (${t('admin.inactive')})` }))]} />
      <div className="grid gap-4 sm:grid-cols-2">
        <SelectField label={t('admin.editor.gender')} required {...register('gender')}
          options={GENDERS.map((g) => ({ value: g, label: t(`admin.gender.${g}`) }))} />
        <SelectField label={t('admin.editor.ageGroup')} {...register('ageGroup')}
          options={[{ value: '', label: t('admin.editor.noAgeGroup') }, ...AGE_GROUPS.map((a) => ({ value: a, label: t(`admin.ageGroup.${a}`) }))]} />
      </div>
      <SelectField label={t('admin.editor.taxCategory')} hint={t('admin.editor.taxHint')} required {...register('taxCategory')}
        options={TAX_CATEGORIES.map((c) => ({ value: c, label: t(`admin.taxCategory.${c}`) }))} />
      <div className="pt-2">
        <Button type="submit" loading={create.isPending || action.isPending}>
          {product ? t('admin.editor.saveContinue') : t('admin.editor.createDraft')}
        </Button>
      </div>
    </form>
  );
}

export function StepHeading({ title, body }: { title: string; body: string }) {
  return (
    <div className="grid gap-1">
      <h2 className="text-xl font-bold">{title}</h2>
      <p className="text-sm text-steel">{body}</p>
    </div>
  );
}
