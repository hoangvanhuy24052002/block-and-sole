import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { ApiError } from '@/lib/api';
import { Button } from '@/components/ui/Button';
import { SelectField } from '@/components/ui/Field';
import { toast } from '@/components/ui/toast-store';
import { useSession } from '@/features/auth/queries';
import { FormAlert } from '../components';
import { saveErrorMessage } from '../format';
import { hasPermission } from '../nav';
import { useLocations, useProductAction, useReloadProduct } from '../productQueries';
import type { AdminColourway, AdminProduct } from '../types';
import { StepHeading } from './BasicsStep';

/** Step 6: units on hand per size and location. Each save is a stock movement in the ledger. */
export function StockStep({ product, onNext }: { product: AdminProduct; onNext: () => void }) {
  const { t } = useTranslation();
  const { data: session } = useSession();
  const canStock = hasPermission(session?.user, 'stock.manage');
  const locations = useLocations();
  const [location, setLocation] = useState('');
  const chosen = location || String(locations.data?.find((l) => l.shipsOnline)?.id ?? locations.data?.[0]?.id ?? '');
  const sized = product.colourways.filter((c) => c.variants.length > 0);

  return (
    <div className="grid gap-6">
      <StepHeading title={t('admin.editor.step.stock')} body={t('admin.stock.intro')} />
      {!canStock ? (
        <p className="rounded-control bg-offwhite p-3 text-sm">{t('admin.stock.noPermission')}</p>
      ) : sized.length === 0 ? (
        <p className="text-sm">{t('admin.stock.needSizes')}</p>
      ) : (
        <>
          <div className="max-w-sm">
            <SelectField label={t('admin.stock.location')} value={chosen} onChange={(e) => setLocation(e.target.value)}
              options={(locations.data ?? []).map((l) => ({
                value: String(l.id), label: l.shipsOnline ? `${l.name} (${t('admin.stock.online')})` : l.name,
              }))} />
          </div>
          {chosen && sized.map((colour) => (
            <ColourStock key={`${colour.id}-${chosen}`} productId={product.id} colour={colour} locationId={Number(chosen)} />
          ))}
        </>
      )}
      <div><Button onClick={onNext}>{t('admin.editor.continue')}</Button></div>
    </div>
  );
}

function ColourStock({ productId, colour, locationId }: { productId: number; colour: AdminColourway; locationId: number }) {
  const { t } = useTranslation();
  const action = useProductAction();
  const reload = useReloadProduct(productId);
  const level = (variantId: number) =>
    colour.variants.find((v) => v.id === variantId)?.stock.find((s) => s.locationId === locationId);
  const saved = (variantId: number) => String(level(variantId)?.onHand ?? 0);
  // What was typed, with the number that was on screen then: a sale made meanwhile must not be overwritten.
  const [edits, setEdits] = useState<Record<number, { value: string; seen: number }>>({});
  const [error, setError] = useState<string | null>(null);
  const value = (variantId: number) => edits[variantId]?.value ?? saved(variantId);
  const changed = colour.variants.filter((v) => value(v.id) !== saved(v.id));

  return (
    <form noValidate className="grid gap-3 rounded-control border border-line p-4" onSubmit={(event) => {
      event.preventDefault();
      setError(null);
      action.mutate({
        kind: 'stock', colourwayId: colour.id, locationId,
        quantities: changed.map((v) => ({ variantId: v.id, onHand: Number(value(v.id) || 0), seenOnHand: edits[v.id]?.seen ?? 0 })),
      }, {
        onSuccess: () => { setEdits({}); toast.success(t('admin.stock.saved', { name: colour.name })); },
        onError: (e) => {
          if (e instanceof ApiError && e.code === 'STALE_VERSION') {
            setError(t('admin.stock.changedMeanwhile'));
            setEdits({});
            void reload();
          } else {
            setError(saveErrorMessage(t, e));
          }
        },
      });
    }}>
      <h3 className="font-semibold">{colour.name} <span className="font-normal text-steel">· {colour.styleCode}</span></h3>
      <FormAlert message={error} />
      <div className="grid grid-cols-3 gap-2 sm:grid-cols-6 lg:grid-cols-8">
        {colour.variants.map((variant) => {
          const reserved = level(variant.id)?.reserved ?? 0;
          return (
            <label key={variant.id} className="grid gap-1 text-sm">
              <span className="font-semibold">{variant.sizeLabel}</span>
              <input inputMode="numeric" value={value(variant.id)} aria-describedby={reserved ? `res-${colour.id}-${variant.id}` : undefined}
                onChange={(e) => setEdits({
                  ...edits,
                  [variant.id]: {
                    value: e.target.value.replace(/\D/g, '').slice(0, 5),
                    seen: edits[variant.id]?.seen ?? level(variant.id)?.onHand ?? 0,
                  },
                })}
                className="h-10 w-full rounded-control border border-line px-2 hover:border-steel" />
              {reserved > 0 && (
                <span id={`res-${colour.id}-${variant.id}`} className="text-xs text-steel">{t('admin.stock.reserved', { count: reserved })}</span>
              )}
            </label>
          );
        })}
      </div>
      <div>
        <Button type="submit" variant="secondary" disabled={changed.length === 0} loading={action.isPending}>
          {t('admin.stock.save', { count: changed.length })}
        </Button>
      </div>
    </form>
  );
}
