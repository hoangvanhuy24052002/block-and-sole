import { useTranslation } from 'react-i18next';
import { formatPrice } from '@/features/catalog/format';
import { formatPoints } from '@/features/rewards/format';

export function TotalRow({ label, value }: { label: string; value: string }) {
  return (
    <div className="flex justify-between">
      <dt>{label}</dt>
      <dd className="font-semibold">{value}</dd>
    </div>
  );
}

interface Discounts {
  discount: number;
  couponCode?: string;
  promotionName?: string;
  promotionDiscount?: number;
  rewardPoints: number;
  rewardDiscount: number;
}

/** What took money off an order, each by its own name: the promotion, the promo code and the points. */
export function DiscountRows({ order }: { order: Discounts }) {
  const { t } = useTranslation();
  const promotion = order.promotionName ? order.promotionDiscount ?? 0 : 0;
  // The code's part: what is left after the promotion and the points.
  const code = Math.round((order.discount - (order.promotionDiscount ?? 0) - order.rewardDiscount) * 100) / 100;
  return (
    <>
      {promotion > 0 && <TotalRow label={t('bag.promotion', { name: order.promotionName })} value={`−${formatPrice(promotion)}`} />}
      {code > 0 && (
        <TotalRow label={order.couponCode ? t('bag.coupon.discount', { code: order.couponCode }) : t('orders.discount')}
          value={`−${formatPrice(code)}`} />
      )}
      {order.rewardPoints > 0 && (
        <TotalRow label={t('rewards.line', { points: formatPoints(order.rewardPoints) })} value={`−${formatPrice(order.rewardDiscount)}`} />
      )}
    </>
  );
}
