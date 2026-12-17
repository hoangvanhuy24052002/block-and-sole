import { Link, useParams } from 'react-router';
import { useTranslation } from 'react-i18next';
import { CheckCircle2, Clock, XCircle } from 'lucide-react';
import { buttonClasses } from '@/components/ui/buttonStyles';
import { ErrorState, Skeleton } from '@/components/ui/States';
import { usePageTitle } from '@/lib/usePageTitle';
import { errorMessage } from '@/features/auth/formErrors';
import { formatPrice } from '@/features/catalog/format';
import { useConfirmOrder } from '@/features/checkout/queries';
import { useSession } from '@/features/auth/queries';
import type { OrderView } from '@/features/checkout/types';

function percent(rate: number): string {
  return `${Number((rate * 100).toFixed(3))}%`;
}

type State = 'confirmed' | 'pending' | 'refunded' | 'expired';

function stateOf(order: OrderView): State {
  if (order.paymentStatus === 'PAID' && order.status !== 'CANCELLED') return 'confirmed';
  if (order.paymentStatus === 'REFUNDED' || order.status === 'CANCELLED') return 'refunded';
  if (order.status === 'EXPIRED') return 'expired';
  return 'pending';
}

/**
 * After payment. The server checks the payment with Stripe before this page says "confirmed";
 * while Stripe is still processing it says so and checks again.
 */
export function OrderConfirmationPage() {
  const { t } = useTranslation();
  const { orderNumber = '' } = useParams();
  const order = useConfirmOrder(orderNumber);
  const signedIn = Boolean(useSession().data?.user);
  usePageTitle(t('confirmation.title'));

  if (order.isPending) {
    return (
      <div aria-busy="true" className="mx-auto grid max-w-3xl gap-6 px-4 py-14 sm:px-8">
        <Skeleton className="h-12 w-2/3" />
        <Skeleton className="h-64" />
      </div>
    );
  }
  if (order.isError) {
    return (
      <div className="mx-auto max-w-3xl px-4 py-14 sm:px-8">
        <ErrorState title={t('confirmation.notFound')} body={errorMessage(t, order.error)} onRetry={() => void order.refetch()} />
      </div>
    );
  }
  const o = order.data;
  const state = stateOf(o);
  const Icon = state === 'confirmed' ? CheckCircle2 : state === 'pending' ? Clock : XCircle;

  return (
    <div className="mx-auto max-w-3xl px-4 py-14 sm:px-8">
      <div role="status" className="flex items-start gap-4">
        <Icon aria-hidden="true" className={state === 'confirmed' ? 'size-10 shrink-0 text-ink' : 'size-10 shrink-0 text-steel'} />
        <div>
          <h1 className="font-wide text-3xl md:text-4xl">{t(`confirmation.${state}.heading`, { name: o.firstName })}</h1>
          <p className="mt-2 text-steel">{t(`confirmation.${state}.body`, { email: o.email, number: o.orderNumber })}</p>
        </div>
      </div>

      <section aria-labelledby="order-heading" className="mt-10 rounded-card bg-offwhite p-6">
        <h2 id="order-heading" className="text-xl font-bold">{t('confirmation.order', { number: o.orderNumber })}</h2>
        <ul className="mt-4 flex flex-col gap-3 text-sm">
          {o.items.map((item) => (
            <li key={item.sku} className="flex justify-between gap-4">
              <span>
                {item.quantity} × {item.brand} {item.name}
                <span className="block text-steel">{item.colourway} · {t('bag.size', { size: item.size })}</span>
              </span>
              <span className="font-semibold">{formatPrice(item.lineTotal)}</span>
            </li>
          ))}
        </ul>
        <dl className="mt-4 flex flex-col gap-2 border-t border-line pt-4 text-sm">
          <Row label={t('checkout.subtotal')} value={formatPrice(o.subtotal)} />
          {o.discount > 0 && <Row label={t('bag.coupon.discount', { code: o.couponCode ?? '' })} value={`−${formatPrice(o.discount)}`} />}
          <Row label={t('checkout.deliveryLine')} value={o.shipping === 0 ? t('bag.delivery.free') : formatPrice(o.shipping)} />
          {o.taxes.map((tax) => (
            <Row key={tax.type} label={t('bag.tax.line', { type: tax.type, rate: percent(tax.rate) })} value={formatPrice(tax.amount)} />
          ))}
          <div className="flex justify-between border-t border-line pt-3 text-base">
            <dt className="font-semibold">{t('checkout.total')}</dt>
            <dd className="font-bold">{formatPrice(o.total)}</dd>
          </div>
          {o.giftCardAmount > 0 && (
            <>
              <Row label={t('checkout.giftCard.line', { last4: o.giftCardLast4 ?? '' })} value={`−${formatPrice(o.giftCardAmount)}`} />
              <Row label={t('checkout.paidByCard')} value={formatPrice(Math.round((o.total - o.giftCardAmount) * 100) / 100)} />
            </>
          )}
        </dl>
        <div className="mt-6 border-t border-line pt-4 text-sm">
          <h3 className="font-semibold">{o.deliveryMethod === 'PICKUP' ? t('confirmation.pickupAt') : t('confirmation.shipTo')}</h3>
          <p className="mt-1 text-steel">{o.deliveryMethod === 'PICKUP' ? o.pickupStore : o.address.join(', ')}</p>
        </div>
      </section>

      <div className="mt-8 flex flex-wrap gap-3">
        <Link to="/" className={buttonClasses('primary', 'lg')}>{t('confirmation.keepShopping')}</Link>
        {state !== 'expired' && <Link to={signedIn ? `/account/orders/${o.orderNumber}` : '/track-order'} className={buttonClasses('secondary', 'lg')}>{t('confirmation.viewOrder')}</Link>}
        {state === 'expired' && <Link to="/bag" className={buttonClasses('secondary', 'lg')}>{t('checkout.backToBag')}</Link>}
      </div>
    </div>
  );
}

function Row({ label, value }: { label: string; value: string }) {
  return (
    <div className="flex justify-between">
      <dt>{label}</dt>
      <dd className="font-semibold">{value}</dd>
    </div>
  );
}
