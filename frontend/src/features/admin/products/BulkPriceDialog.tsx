import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Button } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { SelectField, TextField } from '@/components/ui/Field';
import { toast } from '@/components/ui/toast-store';
import { FormAlert } from '../components';
import { saveErrorMessage } from '../format';
import { useBulkPrice } from '../productQueries';
import type { BulkPriceResult, PriceMode, PriceSet } from '../types';
import { formatMoney, fromLocalInput } from './options';

const MODES: readonly PriceMode[] = ['PERCENT_OFF', 'SALE_PRICE', 'CLEAR_SALE', 'REGULAR_PRICE', 'REGULAR_PERCENT'];

/**
 * Changes the prices of every colour of the chosen products. The admin always sees a preview first;
 * applying is all-or-nothing on the server.
 */
export function BulkPriceDialog({ open, productIds, onClose, onApplied }: {
  open: boolean; productIds: number[]; onClose: () => void; onApplied: () => void;
}) {
  const { t } = useTranslation();
  const bulk = useBulkPrice();
  const [mode, setMode] = useState<PriceMode>('PERCENT_OFF');
  const [value, setValue] = useState('');
  const [startsAt, setStartsAt] = useState('');
  const [endsAt, setEndsAt] = useState('');
  const [preview, setPreview] = useState<BulkPriceResult | null>(null);
  const [error, setError] = useState<string | null>(null);
  const needsValue = mode !== 'CLEAR_SALE';
  const setsSale = mode === 'PERCENT_OFF' || mode === 'SALE_PRICE';

  const reset = () => {
    setPreview(null);
    setError(null);
  };
  const close = () => {
    reset();
    onClose();
  };

  const send = async (apply: boolean) => {
    setError(null);
    try {
      const result = await bulk.mutateAsync({
        productIds,
        mode,
        value: needsValue && value !== '' ? Number(value) : null,
        saleStartsAt: setsSale ? fromLocalInput(startsAt) : null,
        saleEndsAt: setsSale ? fromLocalInput(endsAt) : null,
        apply,
      });
      if (apply) {
        toast.success(t('admin.bulk.applied', { count: result.changed }));
        reset();
        onApplied();
      } else {
        setPreview(result);
      }
    } catch (e) {
      setError(saveErrorMessage(t, e));
    }
  };

  const errors = preview?.rows.filter((row) => row.error) ?? [];
  const changes = preview?.rows.filter((row) => !row.error && differs(row.before, row.after)) ?? [];

  return (
    <Dialog
      open={open}
      onClose={close}
      title={t('admin.bulk.title')}
      description={t('admin.bulk.intro', { count: productIds.length })}
      footer={
        <div className="flex flex-wrap justify-end gap-3">
          <Button variant="ghost" onClick={close}>{t('common.cancel')}</Button>
          {preview ? (
            <Button loading={bulk.isPending} disabled={errors.length > 0 || changes.length === 0} onClick={() => void send(true)}>
              {t('admin.bulk.apply', { count: changes.length })}
            </Button>
          ) : (
            <Button loading={bulk.isPending} onClick={() => void send(false)}>{t('admin.bulk.preview')}</Button>
          )}
        </div>
      }
    >
      <div className="grid gap-4">
        <FormAlert message={error} />
        <SelectField label={t('admin.bulk.mode')} value={mode}
          onChange={(e) => { setMode(e.target.value as PriceMode); reset(); }}
          options={MODES.map((m) => ({ value: m, label: t(`admin.bulk.modes.${m}`) }))} />
        {needsValue && (
          <TextField label={t(`admin.bulk.valueLabel.${mode}`)} type="number" inputMode="decimal" step="0.01" required
            value={value} onChange={(e) => { setValue(e.target.value); reset(); }} />
        )}
        {setsSale && (
          <div className="grid gap-4 sm:grid-cols-2">
            <TextField label={t('admin.colours.saleStarts')} hint={t('admin.storeTime')} type="datetime-local" value={startsAt}
              onChange={(e) => { setStartsAt(e.target.value); reset(); }} />
            <TextField label={t('admin.colours.saleEnds')} hint={t('admin.storeTime')} type="datetime-local" value={endsAt}
              onChange={(e) => { setEndsAt(e.target.value); reset(); }} />
          </div>
        )}

        {preview && (
          <div className="grid gap-2" aria-live="polite">
            <p className="text-sm font-semibold">
              {errors.length > 0 ? t('admin.bulk.hasErrors', { count: errors.length }) : t('admin.bulk.willChange', { count: changes.length })}
            </p>
            <div className="max-h-72 overflow-auto rounded-control border border-line">
              <table className="w-full text-left text-sm">
                <caption className="sr-only">{t('admin.bulk.previewCaption')}</caption>
                <thead className="sticky top-0 bg-offwhite">
                  <tr>
                    <th scope="col" className="px-3 py-2 font-semibold">{t('admin.bulk.colour')}</th>
                    <th scope="col" className="px-3 py-2 font-semibold">{t('admin.audit.before')}</th>
                    <th scope="col" className="px-3 py-2 font-semibold">{t('admin.audit.after')}</th>
                  </tr>
                </thead>
                <tbody>
                  {preview.rows.map((row) => (
                    <tr key={row.colourwayId} className="border-t border-line align-top">
                      <td className="px-3 py-2">
                        <p className="font-semibold">{row.productName}</p>
                        <p className="text-steel">{row.colourName} · {row.styleCode}</p>
                      </td>
                      <td className="px-3 py-2"><PriceText price={row.before} /></td>
                      <td className="px-3 py-2">
                        {row.error ? <span className="font-medium text-brick">{row.error}</span> : <PriceText price={row.after} />}
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          </div>
        )}
      </div>
    </Dialog>
  );
}

function differs(a: PriceSet, b: PriceSet) {
  return a.regularPrice !== b.regularPrice || a.salePrice !== b.salePrice || a.saleStartsAt !== b.saleStartsAt
    || a.saleEndsAt !== b.saleEndsAt;
}

function PriceText({ price }: { price: PriceSet }) {
  const { t } = useTranslation();
  if (price.salePrice === undefined || price.salePrice === null) return <span>{formatMoney(price.regularPrice)}</span>;
  return (
    <span>
      {t('admin.bulk.saleOf', { sale: formatMoney(price.salePrice), regular: formatMoney(price.regularPrice) })}
    </span>
  );
}
