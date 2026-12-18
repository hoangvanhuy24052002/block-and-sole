import { useNavigate } from 'react-router';
import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { ShoppingBag } from 'lucide-react';
import { Button } from '@/components/ui/Button';
import { toast } from '@/components/ui/toast-store';
import { useAddToBag } from './queries';
import { useBagDrawer } from './drawerStore';
import { bagErrorMessage } from './errors';

const MAX_PER_SIZE = 10;

/**
 * Quantity and the main button of the buying panel. It reads "Select size" until a size is chosen, then
 * "Add to bag" (spec section 2). Adding opens the bag drawer. On phones the row sticks to the bottom.
 */
export function AddToBag({ sku, soldOut, remaining, limit, onNeedSize }: {
  sku: string | null;
  soldOut: boolean;
  /** Units left when few are left. */
  remaining?: number;
  /** Most pairs this customer may still buy (a release's purchase limit). */
  limit?: number;
  onNeedSize: () => void;
}) {
  const { t } = useTranslation();
  const [quantity, setQuantity] = useState(1);
  const add = useAddToBag();
  const openDrawer = useBagDrawer((s) => s.open);
  const max = Math.max(1, Math.min(MAX_PER_SIZE, remaining ?? MAX_PER_SIZE, limit ?? MAX_PER_SIZE));
  const value = Math.min(quantity, max);

  const navigate = useNavigate();
  const [buying, setBuying] = useState(false);

  const buyNow = () => {
    if (!sku) {
      onNeedSize();
      return;
    }
    setBuying(true);
    add.mutate({ sku, quantity: value }, {
      onSuccess: () => navigate('/checkout'),
      onError: (error) => toast.error(bagErrorMessage(t, error)),
      onSettled: () => setBuying(false),
    });
  };

  const onClick = () => {
    if (!sku) {
      onNeedSize();
      return;
    }
    add.mutate({ sku, quantity: value }, {
      onSuccess: () => {
        setQuantity(1);
        openDrawer(sku);
      },
      onError: (error) => toast.error(bagErrorMessage(t, error)),
    });
  };

  return (
    <>
    <div className="flex gap-2 max-lg:sticky max-lg:bottom-0 max-lg:z-10 max-lg:-mx-4 max-lg:border-t max-lg:border-line max-lg:bg-paper max-lg:px-4 max-lg:py-3">
      <label className="shrink-0">
        <span className="sr-only">{t('bag.quantity')}</span>
        <select
          value={value}
          disabled={!sku || soldOut}
          onChange={(e) => setQuantity(Number(e.target.value))}
          className="h-14 rounded-control border border-line bg-paper px-3 text-base font-semibold disabled:text-steel"
        >
          {Array.from({ length: max }, (_, i) => i + 1).map((n) => <option key={n} value={n}>{n}</option>)}
        </select>
      </label>
      <Button size="lg" fullWidth onClick={onClick} loading={add.isPending && !buying} disabled={Boolean(sku) && soldOut}
        icon={sku && !soldOut ? <ShoppingBag aria-hidden="true" className="size-5" /> : undefined}>
        {!sku ? t('bag.selectSize') : soldOut ? t('catalog.soldOut') : t('bag.add')}
      </Button>
    </div>
    {sku && !soldOut && (
      <Button variant="secondary" size="lg" fullWidth onClick={buyNow} loading={buying} disabled={add.isPending && !buying}>
        {t('bag.buyNow')}
      </Button>
    )}
    </>
  );
}
