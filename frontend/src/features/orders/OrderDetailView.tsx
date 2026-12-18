import { useState, type ReactNode } from 'react';
import { Link } from 'react-router';
import { useTranslation } from 'react-i18next';
import { Award, Check, ExternalLink, FileDown, Package, Star } from 'lucide-react';
import { Badge } from '@/components/ui/Badge';
import { Button } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { toast } from '@/components/ui/toast-store';
import { cn } from '@/lib/cn';
import { errorMessage } from '@/features/auth/formErrors';
import { formatPrice } from '@/features/catalog/format';
import { formatPoints } from '@/features/rewards/format';
import { formatDate, statusTone } from './format';
import type { OrderDetail, OrderStatus } from './types';

function percent(rate: number) {
  return `${Number((rate * 100).toFixed(3))}%`;
}

const SHIP_STEPS = ['CONFIRMED', 'PACKED', 'SHIPPED', 'DELIVERED'] as const;
const PICKUP_STEPS = ['CONFIRMED', 'PACKED', 'READY_FOR_PICKUP', 'COLLECTED'] as const;
const RANK: Record<OrderStatus, number> = {
  AWAITING_PAYMENT: -1, CONFIRMED: 0, PROCESSING: 0, PACKED: 1, SHIPPED: 2, READY_FOR_PICKUP: 2,
  OUT_FOR_DELIVERY: 2, DELIVERED: 3, COLLECTED: 3, CANCELLED: -1, EXPIRED: -1,
};

/**
 * One order as its owner sees it: progress, shipments with tracking links, items, totals, timeline, and
 * the invoice and cancel actions. Used by the account and by guest order tracking.
 */
export function OrderDetailView({ order, onCancel, cancelling, onInvoice, extraActions }: {
  order: OrderDetail;
  onCancel: () => Promise<unknown>;
  cancelling: boolean;
  onInvoice: () => Promise<unknown>;
  /** More buttons for the header, such as Return or exchange. */
  extraActions?: ReactNode;
}) {
  const { t } = useTranslation();
  const [confirming, setConfirming] = useState(false);
  const [downloading, setDownloading] = useState(false);
  const pickup = order.deliveryMethod === 'PICKUP';
  const steps = pickup ? PICKUP_STEPS : SHIP_STEPS;
  const rank = RANK[order.status];
  const ended = order.status === 'CANCELLED' || order.status === 'EXPIRED';

  const invoice = async () => {
    setDownloading(true);
    try {
      await onInvoice();
    } catch (error) {
      toast.error(errorMessage(t, error));
    } finally {
      setDownloading(false);
    }
  };

  const cancel = async () => {
    try {
      await onCancel();
      setConfirming(false);
      toast.success(t('orders.cancelled'));
    } catch (error) {
      setConfirming(false);
      toast.error(errorMessage(t, error));
    }
  };

  return (
    <div className="flex flex-col gap-8">
      <header className="flex flex-col gap-3 sm:flex-row sm:items-start sm:justify-between">
        <div>
          <h1 className="font-wide text-2xl md:text-3xl">{t('orders.order', { number: order.orderNumber })}</h1>
          <p className="mt-1 text-sm text-steel">{t('orders.placed', { date: formatDate(order.createdAt) })}</p>
          <div className="mt-3 flex flex-wrap gap-2">
            <Badge tone={statusTone(order.status)}>{t(`orders.status.${order.status}`)}</Badge>
            <Badge>{t(`orders.payment.${order.paymentStatus}`)}</Badge>
          </div>
        </div>
        <div className="flex flex-wrap gap-2">
          {order.invoiceAvailable && (
            <Button variant="secondary" onClick={() => void invoice()} loading={downloading}
              icon={<FileDown aria-hidden="true" className="size-4" />}>
              {t('orders.invoice')}
            </Button>
          )}
          {extraActions}
          {order.cancellable && (
            <Button variant="secondary" onClick={() => setConfirming(true)}>{t('orders.cancel')}</Button>
          )}
        </div>
      </header>

      {order.exchangeFor && (
        <p role="status" className="rounded-card border border-line p-4 text-sm">
          {t(order.heldForReturn ? 'orders.exchangeHeld' : 'orders.exchangeFor', { number: order.exchangeFor })}
        </p>
      )}

      {ended ? (
        <p role="status" className="rounded-card border border-line p-4 text-sm">
          {order.status === 'CANCELLED'
            ? t(order.paymentStatus === 'REFUNDED' ? 'orders.cancelledRefunded' : 'orders.cancelledNote')
            : t('orders.expiredNote')}
        </p>
      ) : (
        <ol aria-label={t('orders.progress')} className="grid grid-cols-4 gap-1">
          {steps.map((step, i) => {
            const done = rank >= i;
            return (
              <li key={step} className="flex flex-col gap-2">
                <span className={cn('h-1.5 rounded-full', done ? 'bg-ink' : 'bg-line')} />
                <span className={cn('flex items-center gap-1 text-xs font-semibold sm:text-sm', done ? 'text-ink' : 'text-steel')}>
                  {done && <Check aria-hidden="true" className="size-4 shrink-0" />}
                  {t(`orders.step.${step}`)}
                  <span className="sr-only">{done ? t('orders.stepDone') : t('orders.stepTodo')}</span>
                </span>
              </li>
            );
          })}
        </ol>
      )}

      {order.shipments.length > 0 && (
        <section aria-labelledby="shipments-heading" className="flex flex-col gap-3">
          <h2 id="shipments-heading" className="text-xl font-bold">{t('orders.shipments', { count: order.shipments.length })}</h2>
          <ul className="flex flex-col gap-3">
            {order.shipments.map((s) => (
              <li key={s.id} className="flex flex-col gap-3 rounded-card border border-line p-4 sm:flex-row sm:items-center sm:justify-between">
                <div className="flex gap-3">
                  <Package aria-hidden="true" className="mt-0.5 size-5 shrink-0" />
                  <div className="text-sm">
                    <p className="font-semibold">
                      {s.carrierName} · {t(`orders.shipmentStatus.${s.status}`)}
                    </p>
                    <p className="text-steel">
                      {t('orders.trackingNumber', { number: s.trackingNumber })} ·{' '}
                      {s.deliveredAt ? t('orders.deliveredOn', { date: formatDate(s.deliveredAt) })
                        : t('orders.shippedOn', { date: formatDate(s.shippedAt) })}
                    </p>
                    <p className="text-steel">
                      {s.items.map((i) => `${i.quantity} × ${i.name} (${t('bag.size', { size: i.size })})`).join(', ')}
                    </p>
                  </div>
                </div>
                {s.trackingUrl && (
                  <a href={s.trackingUrl} target="_blank" rel="noopener noreferrer"
                    className="inline-flex items-center gap-1.5 self-start text-sm font-semibold underline underline-offset-4">
                    {t('orders.track', { carrier: s.carrierName })}
                    <ExternalLink aria-hidden="true" className="size-4" />
                    <span className="sr-only">{t('orders.opensNewTab')}</span>
                  </a>
                )}
              </li>
            ))}
          </ul>
        </section>
      )}

      <div className="grid items-start gap-8 lg:grid-cols-[1fr_20rem]">
        <section aria-labelledby="items-heading" className="flex flex-col gap-3">
          <h2 id="items-heading" className="text-xl font-bold">{t('orders.items')}</h2>
          <ul className="flex flex-col divide-y divide-line border-y border-line">
            {order.items.map((item) => (
              <li key={item.sku} className="flex flex-col gap-2 py-4 sm:flex-row sm:justify-between">
                <div className="text-sm">
                  <p className="font-semibold">
                    {item.productSlug
                      ? <Link to={`/products/${item.productSlug}`} className="hover:underline">{item.brand} {item.name}</Link>
                      : <>{item.brand} {item.name}</>}
                  </p>
                  <p className="text-steel">{item.colourway} · {t('bag.size', { size: item.size })} · {t('orders.qty', { count: item.quantity })}</p>
                  {item.cancelledQuantity > 0 && (
                    <p className="font-semibold text-brick">{t('orders.unitsCancelled', { count: item.cancelledQuantity })}</p>
                  )}
                  {item.productSlug && ['DELIVERED', 'COLLECTED'].includes(order.status) && (
                    <Link to={`/products/${item.productSlug}#reviews`}
                      className="mt-1 inline-flex items-center gap-1 font-semibold underline underline-offset-4">
                      <Star aria-hidden="true" className="size-4" />{t('orders.review')}
                    </Link>
                  )}
                </div>
                <p className="text-sm font-semibold">{formatPrice(item.lineTotal)}</p>
              </li>
            ))}
          </ul>
        </section>

        <aside aria-labelledby="totals-heading" className="flex flex-col gap-4 rounded-card bg-offwhite p-6">
          <h2 id="totals-heading" className="text-lg font-bold">{t('orders.summary')}</h2>
          <dl className="flex flex-col gap-2 text-sm">
            <Row label={t('checkout.subtotal')} value={formatPrice(order.subtotal)} />
            {order.promotionName && (order.promotionDiscount ?? 0) > 0 && (
              <Row label={t('bag.promotion', { name: order.promotionName })} value={`−${formatPrice(order.promotionDiscount ?? 0)}`} />
            )}
            {codeDiscount(order) > 0 && (
              <Row label={order.couponCode ? t('bag.coupon.discount', { code: order.couponCode }) : t('orders.discount')}
                value={`−${formatPrice(codeDiscount(order))}`} />
            )}
            {order.rewardPoints > 0 && (
              <Row label={t('rewards.line', { points: formatPoints(order.rewardPoints) })} value={`−${formatPrice(order.rewardDiscount)}`} />
            )}
            <Row label={t('checkout.deliveryLine')} value={order.shipping === 0 ? t('bag.delivery.free') : formatPrice(order.shipping)} />
            {order.taxes.map((tax) => (
              <Row key={tax.type} label={t('bag.tax.line', { type: tax.type, rate: percent(tax.rate) })} value={formatPrice(tax.amount)} />
            ))}
            <div className="flex justify-between border-t border-line pt-3 text-base">
              <dt className="font-semibold">{t('checkout.total')}</dt>
              <dd className="font-bold">{formatPrice(order.total)}</dd>
            </div>
            {order.giftCardAmount > 0 && (
              <>
                <Row label={t('checkout.giftCard.line', { last4: order.giftCardLast4 ?? '' })} value={`−${formatPrice(order.giftCardAmount)}`} />
                <Row label={t('checkout.paidByCard')} value={formatPrice(Math.round((order.total - order.giftCardAmount) * 100) / 100)} />
              </>
            )}
          </dl>
          {order.pointsEarned !== undefined && (
            <p className="flex items-center gap-2 text-sm font-semibold">
              <Award aria-hidden="true" className="size-4" />{t('rewards.earnedOnOrder', { points: formatPoints(order.pointsEarned) })}
            </p>
          )}
          <div className="border-t border-line pt-4 text-sm">
            <h3 className="font-semibold">{pickup ? t('confirmation.pickupAt') : t('confirmation.shipTo')}</h3>
            <p className="mt-1 text-steel">{pickup ? order.pickupStore : order.address.join(', ')}</p>
          </div>
        </aside>
      </div>

      <section aria-labelledby="timeline-heading" className="flex flex-col gap-3">
        <h2 id="timeline-heading" className="text-xl font-bold">{t('orders.timeline')}</h2>
        <ol className="flex flex-col gap-3 border-l-2 border-line pl-4">
          {order.history.map((h, i) => (
            <li key={`${h.field}-${h.status}-${i}`} className="text-sm">
              <p className="font-semibold">
                {h.field === 'ORDER' ? t(`orders.status.${h.status}`) : t(`orders.payment.${h.status}`)}
              </p>
              <p className="text-steel">
                <time dateTime={h.at}>{formatDate(h.at, true)}</time>
                {h.note ? ` · ${h.note}` : ''}
              </p>
            </li>
          ))}
        </ol>
      </section>

      <Dialog open={confirming} onClose={() => setConfirming(false)} title={t('orders.cancelTitle')}
        description={order.paymentStatus === 'PAID' ? t('orders.cancelPaid', { amount: formatPrice(order.total) }) : t('orders.cancelUnpaid')}
        footer={
          <div className="flex w-full flex-col-reverse gap-2 sm:flex-row sm:justify-end">
            <Button variant="secondary" onClick={() => setConfirming(false)}>{t('orders.keep')}</Button>
            <Button onClick={() => void cancel()} loading={cancelling}>{t('orders.confirmCancel')}</Button>
          </div>
        }
      >
        <p className="text-sm text-steel">{t('orders.cancelHelp')}</p>
      </Dialog>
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

/** The code's part of the discount: what is left after the promotion and the points. */
function codeDiscount(order: OrderDetail): number {
  return Math.round((order.discount - (order.promotionDiscount ?? 0) - (order.rewardDiscount ?? 0)) * 100) / 100;
}
