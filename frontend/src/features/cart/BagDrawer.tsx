import { useState } from 'react';
import { Link, useLocation } from 'react-router';
import { useTranslation } from 'react-i18next';
import { Dialog } from '@/components/ui/Dialog';
import { Button } from '@/components/ui/Button';
import { buttonClasses } from '@/components/ui/buttonStyles';
import { ProductImage } from '@/features/catalog/components/ProductImage';
import { formatPrice } from '@/features/catalog/format';
import { useCart } from './queries';
import { useBagDrawer } from './drawerStore';

/** Slides in after "Add to bag": what was added, the bag total, and the way to the bag. */
export function BagDrawer() {
  const { t } = useTranslation();
  const addedSku = useBagDrawer((s) => s.addedSku);
  const close = useBagDrawer((s) => s.close);
  const cart = useCart();
  const location = useLocation();

  // Navigating closes the drawer (reset during render, not in an effect).
  const [lastPath, setLastPath] = useState(location.pathname);
  if (lastPath !== location.pathname) {
    setLastPath(location.pathname);
    if (addedSku) close();
  }

  const line = cart.data?.items.find((l) => l.sku === addedSku);
  return (
    <Dialog
      open={addedSku !== null}
      onClose={close}
      title={t('bag.added')}
      variant="drawer"
      footer={
        <div className="flex w-full flex-col gap-2">
          {cart.data?.readyForCheckout && (
            <Link to="/checkout" onClick={close} className={buttonClasses('primary', 'lg', true)}>{t('bag.checkout')}</Link>
          )}
          <Link to="/bag" onClick={close}
            className={buttonClasses(cart.data?.readyForCheckout ? 'secondary' : 'primary', 'lg', true)}>
            {t('bag.viewBag', { count: cart.data?.itemCount ?? 0 })}
          </Link>
          <Button variant="secondary" size="lg" fullWidth onClick={close}>{t('bag.keepShopping')}</Button>
        </div>
      }
    >
      {line && (
        <div className="flex gap-4">
          <div className="size-24 shrink-0 bg-offwhite">
            {line.image && <ProductImage image={line.image} sizes="96px" alt="" />}
          </div>
          <div className="flex flex-col gap-1 text-sm">
            <p className="font-semibold text-steel">{line.brand}</p>
            <p className="text-base font-bold">{line.name}</p>
            <p className="text-steel">{line.colourway} · {t('bag.size', { size: line.size })}</p>
            <p>{t('bag.qty', { count: line.quantity })}</p>
            {line.lineTotal !== undefined && <p className="font-semibold">{formatPrice(line.lineTotal)}</p>}
          </div>
        </div>
      )}
      {cart.data && (
        <dl className="mt-6 flex justify-between border-t border-line pt-4 text-sm">
          <dt>{t('bag.subtotalItems', { count: cart.data.itemCount })}</dt>
          <dd className="font-semibold">{formatPrice(cart.data.subtotal)}</dd>
        </dl>
      )}
    </Dialog>
  );
}
