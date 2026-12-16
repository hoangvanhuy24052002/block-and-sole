import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Trash2 } from 'lucide-react';
import { Badge } from '@/components/ui/Badge';
import { Button, IconButton } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { SelectField, TextField } from '@/components/ui/Field';
import { toast } from '@/components/ui/toast-store';
import { FormAlert } from '../components';
import { saveErrorMessage } from '../format';
import { useProductAction, useSizeSystems } from '../productQueries';
import type { AdminColourway, AdminProduct, AdminVariant, Width } from '../types';
import { StepHeading } from './BasicsStep';
import { WIDTHS } from './options';

/** The size system a new size run should start from, from who the shoe is for. */
function defaultSystem(product: AdminProduct): string {
  if (product.gender === 'KIDS') return product.ageGroup === 'BIG_KIDS' ? 'US_Y' : 'US_C';
  return product.gender === 'WOMEN' ? 'US_W' : 'US_M';
}

/** Step 5: sizes per colour. A size run makes every size in a range, each with its own SKU. */
export function SizesStep({ product, onNext }: { product: AdminProduct; onNext: () => void }) {
  const { t } = useTranslation();
  return (
    <div className="grid gap-6">
      <StepHeading title={t('admin.editor.step.sizes')} body={t('admin.sizes.intro')} />
      {product.colourways.length === 0 && <p className="text-sm">{t('admin.editor.needColourFirst')}</p>}
      {product.colourways.map((colour) => <ColourSizes key={colour.id} product={product} colour={colour} />)}
      <div><Button onClick={onNext}>{t('admin.editor.continue')}</Button></div>
    </div>
  );
}

function ColourSizes({ product, colour }: { product: AdminProduct; colour: AdminColourway }) {
  const { t } = useTranslation();
  const systems = useSizeSystems();
  const action = useProductAction();
  const existing = colour.variants[0]?.sizeSystem;
  const [system, setSystem] = useState(existing ?? defaultSystem(product));
  const sizes = systems.data?.find((s) => s.code === system)?.sizes ?? [];
  const [from, setFrom] = useState('');
  const [to, setTo] = useState('');
  const [width, setWidth] = useState<Width>('STANDARD');
  const [weight, setWeight] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [deleting, setDeleting] = useState<AdminVariant | null>(null);
  const first = from || sizes[0] || '';
  const last = to || sizes[sizes.length - 1] || '';

  return (
    <section className="grid gap-4 rounded-control border border-line p-4" aria-labelledby={`sizes-${colour.id}`}>
      <h3 id={`sizes-${colour.id}`} className="font-semibold">{colour.name} <span className="font-normal text-steel">· {colour.styleCode}</span></h3>

      <form noValidate className="grid gap-3" onSubmit={(event) => {
        event.preventDefault();
        setError(null);
        action.mutate({
          kind: 'sizes', colourwayId: colour.id, sizeSystem: system, from: first, to: last, width,
          weightGrams: weight ? Number(weight) : null,
        }, {
          onSuccess: () => toast.success(t('admin.sizes.generated', { name: colour.name })),
          onError: (e) => setError(saveErrorMessage(t, e)),
        });
      }}>
        <FormAlert message={error} />
        <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-5">
          <SelectField label={t('admin.sizes.system')} value={system} disabled={existing !== undefined}
            hint={existing !== undefined ? t('admin.sizes.systemFixed') : undefined}
            onChange={(e) => { setSystem(e.target.value); setFrom(''); setTo(''); }}
            options={(systems.data ?? [{ code: system, sizes: [] }]).map((s) => ({ value: s.code, label: t(`admin.sizeSystem.${s.code}`, s.code) }))} />
          <SelectField label={t('admin.sizes.from')} value={first} onChange={(e) => setFrom(e.target.value)}
            options={sizes.map((s) => ({ value: s, label: s }))} />
          <SelectField label={t('admin.sizes.to')} value={last} onChange={(e) => setTo(e.target.value)}
            options={sizes.map((s) => ({ value: s, label: s }))} />
          <SelectField label={t('admin.sizes.width')} value={width} onChange={(e) => setWidth(e.target.value as Width)}
            options={WIDTHS.map((w) => ({ value: w, label: t(`admin.width.${w}`) }))} />
          <TextField label={t('admin.sizes.weight')} inputMode="numeric" value={weight}
            onChange={(e) => setWeight(e.target.value.replace(/\D/g, '').slice(0, 5))} />
        </div>
        <div>
          <Button type="submit" variant="secondary" loading={action.isPending && action.variables.kind === 'sizes'}>
            {t('admin.sizes.generate')}
          </Button>
        </div>
      </form>

      {colour.variants.length > 0 && (
        <div className="overflow-x-auto">
          <table className="w-full min-w-[40rem] text-left text-sm">
            <caption className="sr-only">{t('admin.sizes.caption', { name: colour.name })}</caption>
            <thead className="border-b border-line text-steel">
              <tr>
                <th scope="col" className="px-2 py-2 font-semibold">{t('admin.sizes.size')}</th>
                <th scope="col" className="px-2 py-2 font-semibold">{t('admin.sizes.sku')}</th>
                <th scope="col" className="px-2 py-2 font-semibold">{t('admin.sizes.barcode')}</th>
                <th scope="col" className="px-2 py-2 font-semibold">{t('admin.status')}</th>
                <th scope="col" className="px-2 py-2 text-right font-semibold">{t('admin.actions')}</th>
              </tr>
            </thead>
            <tbody>
              {colour.variants.map((variant) => <VariantRow key={variant.id} variant={variant} onDelete={() => setDeleting(variant)} />)}
            </tbody>
          </table>
        </div>
      )}

      <Dialog
        open={deleting !== null}
        onClose={() => setDeleting(null)}
        title={t('admin.sizes.deleteTitle')}
        description={deleting ? t('admin.sizes.deleteBody', { size: deleting.sizeLabel, sku: deleting.sku }) : undefined}
        footer={
          <div className="flex flex-wrap justify-end gap-3">
            <Button variant="ghost" onClick={() => setDeleting(null)}>{t('common.cancel')}</Button>
            <Button variant="danger" loading={action.isPending} onClick={() => deleting &&
              action.mutate({ kind: 'deleteVariant', id: deleting.id, version: deleting.version }, {
                onSuccess: () => { toast.success(t('admin.sizes.deleted', { sku: deleting.sku })); setDeleting(null); },
                onError: (e) => toast.error(saveErrorMessage(t, e)),
              })}>
              {t('admin.delete')}
            </Button>
          </div>
        }
      >
        <p className="text-sm text-steel">{t('admin.sizes.deleteNote')}</p>
      </Dialog>
    </section>
  );
}

function VariantRow({ variant, onDelete }: { variant: AdminVariant; onDelete: () => void }) {
  const { t } = useTranslation();
  const action = useProductAction();
  const [barcode, setBarcode] = useState(variant.barcode ?? '');
  const changed = barcode !== (variant.barcode ?? '');
  const save = (active: boolean) =>
    action.mutate({
      kind: 'updateVariant', id: variant.id, barcode: barcode.trim(), weightGrams: variant.weightGrams ?? null, active,
      version: variant.version,
    }, {
      onSuccess: () => toast.success(t('admin.sizes.saved', { sku: variant.sku })),
      onError: (e) => toast.error(saveErrorMessage(t, e)),
    });

  return (
    <tr className="border-b border-line last:border-0">
      <td className="px-2 py-2 font-semibold">
        {variant.sizeLabel}
        {variant.width !== 'STANDARD' && <span className="font-normal text-steel"> · {t(`admin.width.${variant.width}`)}</span>}
      </td>
      <td className="px-2 py-2 font-mono text-xs">{variant.sku}</td>
      <td className="px-2 py-2">
        <div className="flex items-center gap-2">
          <input aria-label={t('admin.sizes.barcodeFor', { sku: variant.sku })} inputMode="numeric" maxLength={14} value={barcode}
            onChange={(e) => setBarcode(e.target.value.replace(/\D/g, ''))}
            className="h-9 w-36 rounded-control border border-line px-2 text-sm hover:border-steel" />
          {changed && (
            <Button size="sm" variant="secondary" loading={action.isPending} onClick={() => save(variant.active)}>{t('admin.save')}</Button>
          )}
        </div>
      </td>
      <td className="px-2 py-2">
        <Badge tone={variant.active ? 'success' : 'neutral'}>{variant.active ? t('admin.active') : t('admin.inactive')}</Badge>
      </td>
      <td className="px-2 py-2">
        <div className="flex justify-end gap-1">
          <Button size="sm" variant="ghost" loading={action.isPending && !changed} onClick={() => save(!variant.active)}>
            {variant.active ? t('admin.sizes.deactivate') : t('admin.sizes.activate')}
            <span className="sr-only"> {variant.sku}</span>
          </Button>
          <IconButton label={t('admin.deleteNamed', { name: variant.sku })} onClick={onDelete}>
            <Trash2 className="size-4" aria-hidden="true" />
          </IconButton>
        </div>
      </td>
    </tr>
  );
}
