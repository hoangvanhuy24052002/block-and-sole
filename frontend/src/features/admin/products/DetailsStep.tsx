import { useState } from 'react';
import { useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { z } from 'zod';
import { useTranslation } from 'react-i18next';
import { Button } from '@/components/ui/Button';
import { Checkbox, TextAreaField, TextField } from '@/components/ui/Field';
import { toast } from '@/components/ui/toast-store';
import { applyServerErrors } from '@/features/auth/formErrors';
import { FormAlert, FrenchFields } from '../components';
import { saveErrorMessage } from '../format';
import { useAdminCategories } from '../queries';
import { useProductAction } from '../productQueries';
import type { AdminProduct } from '../types';
import { StepHeading } from './BasicsStep';
import { fromLocalInput, toInput, toLocalInput } from './options';

const TEXT_FIELDS = ['upperMaterial', 'material', 'soleMaterial', 'closure', 'cushioning', 'activity'] as const;
const LIMITS: Record<(typeof TEXT_FIELDS)[number], number> = {
  upperMaterial: 120, material: 40, soleMaterial: 120, closure: 80, cushioning: 120, activity: 60,
};

/** Step 2: categories, description, materials and search details. Prices live on each colour (step 3). */
export function DetailsStep({ product, onNext }: { product: AdminProduct; onNext: () => void }) {
  const { t } = useTranslation();
  const categories = useAdminCategories();
  const action = useProductAction();
  const [formError, setFormError] = useState<string | null>(null);
  const schema = z.object({
    categoryIds: z.array(z.string()).max(20),
    description: z.string().trim().max(5000),
    upperMaterial: z.string().trim().max(120),
    material: z.string().trim().max(40),
    soleMaterial: z.string().trim().max(120),
    closure: z.string().trim().max(80),
    cushioning: z.string().trim().max(120),
    activity: z.string().trim().max(60),
    waterproof: z.boolean(),
    fitNote: z.string().trim().max(300),
    tags: z.string().refine((v) => splitTags(v).length <= 20 && splitTags(v).every((tag) => tag.length <= 40), t('admin.editor.tagsInvalid')),
    releaseAt: z.string(),
    seoTitle: z.string().trim().max(70),
    seoDescription: z.string().trim().max(160),
    featured: z.boolean(),
    descriptionFr: z.string().trim().max(5000),
    fitNoteFr: z.string().trim().max(300),
    seoTitleFr: z.string().trim().max(70),
    seoDescriptionFr: z.string().trim().max(160),
  });
  type Values = z.infer<typeof schema>;
  const input = toInput(product);
  const { register, handleSubmit, formState, setError } = useForm<Values>({
    resolver: zodResolver(schema),
    defaultValues: {
      ...input,
      categoryIds: product.categoryIds.map(String),
      tags: product.tags.join(', '),
      releaseAt: toLocalInput(product.releaseAt),
      descriptionFr: product.fr?.description ?? '',
      fitNoteFr: product.fr?.fitNote ?? '',
      seoTitleFr: product.fr?.seoTitle ?? '',
      seoDescriptionFr: product.fr?.seoDescription ?? '',
    },
  });
  const e = formState.errors;

  const onSubmit = handleSubmit(async ({ descriptionFr, fitNoteFr, seoTitleFr, seoDescriptionFr, ...values }) => {
    setFormError(null);
    const blank = (v: string) => v || undefined;
    try {
      await action.mutateAsync({
        kind: 'update',
        id: product.id,
        input: {
          ...input,
          ...values,
          categoryIds: values.categoryIds.map(Number),
          tags: splitTags(values.tags),
          releaseAt: fromLocalInput(values.releaseAt),
          fr: {
            description: blank(descriptionFr), fitNote: blank(fitNoteFr),
            seoTitle: blank(seoTitleFr), seoDescription: blank(seoDescriptionFr),
          },
        },
      });
      toast.success(t('admin.editor.saved'));
      onNext();
    } catch (error) {
      const fieldMessage = applyServerErrors(t, error, setError,
        ['description', ...TEXT_FIELDS, 'fitNote', 'tags', 'releaseAt', 'seoTitle', 'seoDescription']);
      setFormError(fieldMessage === null ? null : saveErrorMessage(t, error));
    }
  });

  const options = (categories.data ?? []).filter((c) => c.active || product.categoryIds.includes(c.id))
    .sort((a, b) => a.path.localeCompare(b.path));

  return (
    <form noValidate onSubmit={onSubmit} className="grid max-w-3xl gap-5">
      <StepHeading title={t('admin.editor.step.details')} body={t('admin.editor.detailsIntro')} />
      <FormAlert message={formError} />

      <fieldset className="grid gap-2">
        <legend className="mb-1 text-sm font-semibold">{t('admin.editor.categories')}</legend>
        <p className="text-sm text-steel">{t('admin.editor.categoriesHint')}</p>
        <div className="grid max-h-64 gap-1 overflow-y-auto rounded-control border border-line p-3 sm:grid-cols-2">
          {options.map((category) => (
            <Checkbox key={category.id} value={String(category.id)} {...register('categoryIds')}
              label={<span>{category.path.replaceAll('/', ' › ')}{!category.active && ` (${t('admin.inactive')})`}</span>} />
          ))}
        </div>
      </fieldset>

      <TextAreaField label={t('admin.description')} rows={6} error={e.description?.message} {...register('description')} />
      <div className="grid gap-4 sm:grid-cols-2">
        {TEXT_FIELDS.map((field) => (
          <TextField key={field} label={t(`admin.editor.fields.${field}`)} maxLength={LIMITS[field]} error={e[field]?.message}
            {...register(field)} />
        ))}
      </div>
      <Checkbox label={t('admin.editor.waterproof')} {...register('waterproof')} />
      <TextField label={t('admin.editor.fitNote')} hint={t('admin.editor.fitNoteHint')} error={e.fitNote?.message} {...register('fitNote')} />
      <TextField label={t('admin.editor.tags')} hint={t('admin.editor.tagsHint')} error={e.tags?.message} {...register('tags')} />
      <TextField label={t('admin.editor.releaseAt')} hint={t('admin.editor.releaseHint')} type="datetime-local"
        error={e.releaseAt?.message} {...register('releaseAt')} />
      <div className="grid gap-4 sm:grid-cols-2">
        <TextField label={t('admin.editor.seoTitle')} maxLength={70} error={e.seoTitle?.message} {...register('seoTitle')} />
        <TextField label={t('admin.editor.seoDescription')} maxLength={160} error={e.seoDescription?.message} {...register('seoDescription')} />
      </div>
      <FrenchFields>
        <TextAreaField lang="fr" label={t('admin.french.field', { label: t('admin.description') })} rows={6}
          error={e.descriptionFr?.message} {...register('descriptionFr')} />
        <TextField lang="fr" label={t('admin.french.field', { label: t('admin.editor.fitNote') })} maxLength={300}
          error={e.fitNoteFr?.message} {...register('fitNoteFr')} />
        <div className="grid gap-4 sm:grid-cols-2">
          <TextField lang="fr" label={t('admin.french.field', { label: t('admin.editor.seoTitle') })} maxLength={70}
            error={e.seoTitleFr?.message} {...register('seoTitleFr')} />
          <TextField lang="fr" label={t('admin.french.field', { label: t('admin.editor.seoDescription') })} maxLength={160}
            error={e.seoDescriptionFr?.message} {...register('seoDescriptionFr')} />
        </div>
      </FrenchFields>
      <Checkbox label={t('admin.editor.featured')} {...register('featured')} />
      <div className="pt-2">
        <Button type="submit" loading={action.isPending}>{t('admin.editor.saveContinue')}</Button>
      </div>
    </form>
  );
}

function splitTags(text: string) {
  return text.split(',').map((tag) => tag.trim()).filter(Boolean);
}
