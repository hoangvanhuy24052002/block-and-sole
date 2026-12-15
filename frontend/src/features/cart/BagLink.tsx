import { Link } from 'react-router';
import { useTranslation } from 'react-i18next';
import { ShoppingBag } from 'lucide-react';
import { useCart } from './queries';

/** Header bag icon with the number of items. The count is part of the link's name for screen readers. */
export function BagLink() {
  const { t } = useTranslation();
  const cart = useCart();
  const count = cart.data?.itemCount ?? 0;
  return (
    <Link to="/bag" aria-label={t('bag.linkLabel', { count })} className="relative rounded-control p-1.5 sm:p-2">
      <ShoppingBag aria-hidden="true" className="size-5" />
      {count > 0 && (
        <span aria-hidden="true"
          className="absolute -right-0.5 -top-0.5 grid h-5 min-w-5 place-items-center rounded-full bg-curb px-1 text-[11px] font-bold text-ink">
          {count > 99 ? '99+' : count}
        </span>
      )}
    </Link>
  );
}
