import { useTranslation } from 'react-i18next';
import { cn } from '@/lib/cn';
import { formatPrice } from '../format';

/** Current price, with the regular price struck through and the discount when on sale. */
export function Price({ price, regularPrice, discountPercent, className, size = 'sm' }: {
  price: number;
  regularPrice: number;
  discountPercent: number;
  className?: string;
  size?: 'sm' | 'lg';
}) {
  const { t } = useTranslation();
  const onSale = price < regularPrice;
  return (
    <p className={cn('flex flex-wrap items-baseline gap-x-2', size === 'lg' ? 'text-2xl font-semibold' : 'text-sm', className)}>
      <span className={cn(onSale && 'text-brick')}>
        {onSale && <span className="sr-only">{t('catalog.salePrice')} </span>}
        {formatPrice(price)}
      </span>
      {onSale && (
        <>
          <s className={cn('text-steel', size === 'lg' ? 'text-base font-normal' : 'text-xs')}>
            <span className="sr-only">{t('catalog.regularPrice')} </span>
            {formatPrice(regularPrice)}
          </s>
          {discountPercent > 0 && (
            <span className={cn('font-semibold text-brick', size === 'lg' ? 'text-base' : 'text-xs')}>
              {t('catalog.percentOff', { percent: discountPercent })}
            </span>
          )}
        </>
      )}
    </p>
  );
}
