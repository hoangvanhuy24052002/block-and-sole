import { useState } from 'react';
import { useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { z } from 'zod';
import { useTranslation } from 'react-i18next';
import { Pencil, Plus, Trash2 } from 'lucide-react';
import { Badge } from '@/components/ui/Badge';
import { Button, IconButton } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { Checkbox, SelectField, TextField } from '@/components/ui/Field';
import { toast } from '@/components/ui/toast-store';
import { useSession } from '@/features/auth/queries';
import { applyServerErrors } from '@/features/auth/formErrors';
import { FormAlert } from '../components';
import { saveErrorMessage } from '../format';
import { hasPermission } from '../nav';
import { useProductAction } from '../productQueries';
import type { AdminColourway, AdminProduct, FilterColour } from '../types';
import { StepHeading } from './BasicsStep';
import { FILTER_COLOURS, formatMoney, fromLocalInput, toLocalInput } from './options';

const LOCKED = 'bg-offwhite text-steel';

/** Step 3: colours, each with its own style code and price. */
export function ColoursStep({ product, onNext }: { product: AdminProduct; onNext: () => void }) {
  const { t } = useTranslation();
  const [editing, setEditing] = useState<AdminColourway | 'new' | null>(product.colourways.length === 0 ? 'new' : null);
  const [deleting, setDeleting] = useState<AdminColourway | null>(null);
  const action = useProductAction();

  return (
    <div className="grid gap-5">
      <StepHeading title={t('admin.editor.step.colours')} body={t('admin.colours.intro')} />
      {product.colourways.length > 0 && (
        <ul className="grid gap-2">
          {product.colourways.map((colour) => (
            <li key={colour.id} className="flex flex-wrap items-center justify-between gap-3 rounded-control border border-line p-3">
              <div className="min-w-0">
                <p className="font-semibold">{colour.name} <span className="font-normal text-steel">· {colour.styleCode}</span></p>
                <p className="text-sm">
                  {colour.salePrice !== undefined
                    ? t('admin.bulk.saleOf', { sale: formatMoney(colour.salePrice), regular: formatMoney(colour.regularPrice) })
                    : formatMoney(colour.regularPrice)}
                </p>
              </div>
              <div className="flex items-center gap-2">
                <Badge tone={colour.active ? 'success' : 'neutral'}>{colour.active ? t('admin.active') : t('admin.inactive')}</Badge>
                <IconButton label={t('admin.editNamed', { name: colour.name })} onClick={() => setEditing(colour)}>
                  <Pencil className="size-4" aria-hidden="true" />
                </IconButton>
                <IconButton label={t('admin.deleteNamed', { name: colour.name })} onClick={() => setDeleting(colour)}>
                  <Trash2 className="size-4" aria-hidden="true" />
                </IconButton>
              </div>
            </li>
          ))}
        </ul>
      )}

      {editing !== null ? (
        <div className="rounded-control border border-line p-4">
          <h3 className="mb-3 font-semibold">{editing === 'new' ? t('admin.colours.add') : t('admin.colours.editNamed', { name: editing.name })}</h3>
          <ColourForm product={product} colour={editing === 'new' ? undefined : editing} onDone={() => setEditing(null)}
            onCancel={product.colourways.length > 0 ? () => setEditing(null) : undefined} />
        </div>
      ) : (
        <div className="flex flex-wrap gap-3">
          <Button variant="secondary" icon={<Plus className="size-4" aria-hidden="true" />} onClick={() => setEditing('new')}>
            {t('admin.colours.add')}
          </Button>
          {product.colourways.length > 0 && <Button onClick={onNext}>{t('admin.editor.continue')}</Button>}
        </div>
      )}

      <Dialog
        open={deleting !== null}
        onClose={() => setDeleting(null)}
        title={t('admin.colours.deleteTitle')}
        description={deleting ? t('admin.colours.deleteBody', { name: deleting.name }) : undefined}
        footer={
          <div className="flex flex-wrap justify-end gap-3">
            <Button variant="ghost" onClick={() => setDeleting(null)}>{t('common.cancel')}</Button>
            <Button variant="danger" loading={action.isPending} onClick={() => deleting &&
              action.mutate({ kind: 'deleteColour', id: deleting.id, version: deleting.version }, {
                onSuccess: () => { toast.success(t('admin.colours.deleted', { name: deleting.name })); setDeleting(null); },
                onError: (error) => toast.error(saveErrorMessage(t, error)),
              })}>
              {t('admin.delete')}
            </Button>
          </div>
        }
      >
        <p className="text-sm text-steel">{t('admin.cannotUndo')}</p>
      </Dialog>
    </div>
  );
}

function ColourForm({ product, colour, onDone, onCancel }: {
  product: AdminProduct; colour: AdminColourway | undefined; onDone: () => void; onCancel?: () => void;
}) {
  const { t } = useTranslation();
  const { data: session } = useSession();
  const canCost = hasPermission(session?.user, 'cost.view');
  // A saved price changes only with pricing permission; a new colour's first price needs only product permission.
  const canPrice = colour === undefined || hasPermission(session?.user, 'pricing.manage');
  const action = useProductAction();
  const [formError, setFormError] = useState<string | null>(null);
  const money = z.string().trim().refine((v) => v === '' || /^\d{1,8}(\.\d{1,2})?$/.test(v), t('admin.colours.moneyInvalid'));
  const schema = z.object({
    styleCode: z.string().trim().min(1, t('auth.required')).max(40)
      .transform((v) => v.toUpperCase())
      .refine((v) => /^[A-Z0-9]+(-[A-Z0-9]+)*$/.test(v), t('admin.colours.styleInvalid')),
    name: z.string().trim().min(1, t('auth.required')).max(120),
    filterColour: z.enum(FILTER_COLOURS as [FilterColour, ...FilterColour[]]),
    regularPrice: money.refine((v) => v !== '' && Number(v) > 0, t('admin.colours.priceRequired')),
    salePrice: money,
    saleStartsAt: z.string(),
    saleEndsAt: z.string(),
    costPrice: money,
    active: z.boolean(),
  }).refine((v) => v.salePrice === '' || Number(v.salePrice) < Number(v.regularPrice),
    { path: ['salePrice'], message: t('admin.colours.saleBelowRegular') });
  type Values = z.input<typeof schema>;
  type Output = z.output<typeof schema>;
  const { register, handleSubmit, formState, setError } = useForm<Values, unknown, Output>({
    resolver: zodResolver(schema),
    defaultValues: {
      styleCode: colour?.styleCode ?? '',
      name: colour?.name ?? '',
      filterColour: colour?.filterColour ?? 'black',
      regularPrice: colour ? colour.regularPrice.toFixed(2) : '',
      salePrice: colour?.salePrice?.toFixed(2) ?? '',
      saleStartsAt: toLocalInput(colour?.saleStartsAt),
      saleEndsAt: toLocalInput(colour?.saleEndsAt),
      costPrice: colour?.costPrice?.toFixed(2) ?? '',
      active: colour?.active ?? true,
    },
  });
  const e = formState.errors;

  const onSubmit = handleSubmit(async (values) => {
    setFormError(null);
    const input = {
      styleCode: values.styleCode,
      name: values.name,
      filterColour: values.filterColour,
      regularPrice: Number(values.regularPrice),
      salePrice: values.salePrice ? Number(values.salePrice) : null,
      saleStartsAt: fromLocalInput(values.saleStartsAt),
      saleEndsAt: fromLocalInput(values.saleEndsAt),
      costPrice: values.costPrice ? Number(values.costPrice) : null,
      active: values.active,
      version: colour?.version,
    };
    try {
      await action.mutateAsync(colour ? { kind: 'updateColour', id: colour.id, input } : { kind: 'addColour', productId: product.id, input });
      toast.success(t('admin.colours.saved', { name: values.name }));
      onDone();
    } catch (error) {
      const fieldMessage = applyServerErrors(t, error, setError,
        ['styleCode', 'name', 'filterColour', 'regularPrice', 'salePrice', 'saleStartsAt', 'saleEndsAt', 'costPrice']);
      setFormError(fieldMessage === null ? null : saveErrorMessage(t, error));
    }
  });

  return (
    <form noValidate onSubmit={onSubmit} className="grid gap-4">
      <FormAlert message={formError} />
      <div className="grid gap-4 sm:grid-cols-2">
        <TextField label={t('admin.colours.name')} hint={t('admin.colours.nameHint')} required error={e.name?.message} {...register('name')} />
        <TextField label={t('admin.colours.styleCode')} hint={t('admin.colours.styleHint')} required autoCapitalize="characters"
          error={e.styleCode?.message} {...register('styleCode')} />
        <SelectField label={t('admin.colours.filterColour')} hint={t('admin.colours.filterHint')} required {...register('filterColour')}
          options={FILTER_COLOURS.map((c) => ({ value: c, label: t(`admin.colourNames.${c}`) }))} />
        <TextField label={t('admin.colours.regularPrice')} inputMode="decimal" required readOnly={!canPrice} className={canPrice ? undefined : LOCKED}
          hint={canPrice ? undefined : t('admin.colours.pricePermission')} error={e.regularPrice?.message} {...register('regularPrice')} />
        <TextField label={t('admin.colours.salePrice')} inputMode="decimal" readOnly={!canPrice} className={canPrice ? undefined : LOCKED} hint={t('admin.colours.saleHint')}
          error={e.salePrice?.message} {...register('salePrice')} />
        {canCost && (
          <TextField label={t('admin.colours.costPrice')} inputMode="decimal" hint={t('admin.colours.costHint')}
            error={e.costPrice?.message} {...register('costPrice')} />
        )}
        <TextField label={t('admin.colours.saleStarts')} hint={t('admin.storeTime')} type="datetime-local" readOnly={!canPrice} className={canPrice ? undefined : LOCKED} error={e.saleStartsAt?.message}
          {...register('saleStartsAt')} />
        <TextField label={t('admin.colours.saleEnds')} hint={t('admin.storeTime')} type="datetime-local" readOnly={!canPrice} className={canPrice ? undefined : LOCKED} error={e.saleEndsAt?.message}
          {...register('saleEndsAt')} />
      </div>
      <Checkbox label={t('admin.colours.activeLabel')} {...register('active')} />
      <div className="flex flex-wrap gap-3 pt-1">
        <Button type="submit" loading={action.isPending}>{t('admin.save')}</Button>
        {onCancel && <Button variant="ghost" onClick={onCancel}>{t('common.cancel')}</Button>}
      </div>
    </form>
  );
}
