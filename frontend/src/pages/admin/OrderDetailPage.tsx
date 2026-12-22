import { useState } from 'react';
import { Link, useParams } from 'react-router';
import { useTranslation } from 'react-i18next';
import {
  ArrowLeft, CircleDollarSign, Download, ExternalLink, FileText, ListX, MapPin, PackageCheck, PackageOpen, RotateCcw, Store, Truck,
  UserCheck, XCircle,
} from 'lucide-react';
import { Badge } from '@/components/ui/Badge';
import { Button } from '@/components/ui/Button';
import { buttonClasses } from '@/components/ui/buttonStyles';
import { Dialog } from '@/components/ui/Dialog';
import { Checkbox, SelectField, TextAreaField, TextField } from '@/components/ui/Field';
import { Skeleton } from '@/components/ui/States';
import { toast } from '@/components/ui/toast-store';
import { AdminPageHeader, FormAlert, LoadError, Panel } from '@/features/admin/components';
import { formatDateTime } from '@/features/admin/format';
import { hasPermission } from '@/features/admin/nav';
import {
  CARRIERS, REFUND_REASONS, TRACKING_NUMBER, openUnits, orderErrorMessage, orderTone, parseAmount, paymentTone, suggestedRefund,
  unitsLeft,
} from '@/features/admin/orders/options';
import { useAdminOrder, useOrderAction, type OrderAction } from '@/features/admin/orders/queries';
import type { AdminOrder, Carrier, OrderStatus, PaymentStatus, RefundReason } from '@/features/admin/orders/types';
import { formatMoney } from '@/features/admin/products/options';
import { useSession } from '@/features/auth/queries';
import { apiDownload } from '@/lib/api';

type DialogKind = 'ship' | 'refund' | 'cancel' | 'cancelItems' | 'collect' | null;

/** One order for staff: what to do next at the top, the items and boxes, then customer, notes and timeline. */
export function OrderDetailPage() {
  const { t } = useTranslation();
  const { number = '' } = useParams();
  const { data: session } = useSession();
  const order = useAdminOrder(number);
  const listPath = hasPermission(session?.user, 'order.view') ? '/admin/orders' : '/admin/pickups';

  return (
    <div className="grid gap-6 [&>*]:min-w-0">
      <Link to={listPath} className="inline-flex items-center gap-1 justify-self-start text-sm font-semibold hover:underline">
        <ArrowLeft className="size-4" aria-hidden="true" />
        {listPath === '/admin/orders' ? t('admin.orders.back') : t('admin.pickups.back')}
      </Link>
      {order.isPending ? (
        <div aria-busy="true" className="grid gap-4">
          <Skeleton className="h-10 w-72" />
          <Skeleton className="h-64 w-full" />
        </div>
      ) : order.isError ? (
        <LoadError error={order.error} onRetry={() => void order.refetch()} />
      ) : (
        <OrderView order={order.data} />
      )}
    </div>
  );
}

function OrderView({ order }: { order: AdminOrder }) {
  const { t } = useTranslation();
  const { data: session } = useSession();
  const action = useOrderAction(order.orderNumber);
  const [dialog, setDialog] = useState<DialogKind>(null);
  const [error, setError] = useState<string | null>(null);
  const canInvoice = hasPermission(session?.user, 'order.view');
  const canReturns = hasPermission(session?.user, 'returns.manage');
  const a = order.actions;

  const run = async (step: OrderAction, done: string) => {
    setError(null);
    try {
      await action.mutateAsync(step);
      toast.success(done);
      return true;
    } catch (e) {
      setError(orderErrorMessage(t, e));
      return false;
    }
  };

  const download = async (kind: 'packing-slip' | 'invoice') => {
    try {
      await apiDownload(`/admin/orders/${order.orderNumber}/${kind}`, `${kind}-${order.orderNumber}.pdf`);
    } catch (e) {
      toast.error(orderErrorMessage(t, e));
    }
  };

  return (
    <>
      <AdminPageHeader
        title={t('admin.orders.orderTitle', { number: order.orderNumber })}
        description={t('admin.orders.placedOn', { when: formatDateTime(order.createdAt) })}
        actions={
          <>
            <Button variant="secondary" icon={<FileText className="size-4" aria-hidden="true" />}
              onClick={() => void download('packing-slip')}>{t('admin.orders.packingSlip')}</Button>
            {canInvoice && (
              <Button variant="secondary" icon={<Download className="size-4" aria-hidden="true" />}
                onClick={() => void download('invoice')}>{t('admin.orders.invoice')}</Button>
            )}
            {canReturns && (
              <Link to={`/admin/returns?q=${order.orderNumber}`} className={buttonClasses('secondary')}>
                <RotateCcw className="size-4" aria-hidden="true" />{t('admin.orders.returnsLink')}
              </Link>
            )}
          </>
        }
      />

      <Panel className="grid gap-4 p-4">
        <div className="flex flex-wrap items-center gap-2">
          <Badge tone={orderTone(order.status)}>{t(`orders.status.${order.status}`)}</Badge>
          <Badge tone={paymentTone(order.paymentStatus)}>{t(`orders.payment.${order.paymentStatus}`)}</Badge>
          <span className="text-sm text-steel">
            {order.deliveryMethod === 'PICKUP' && order.pickupStore
              ? t('admin.orders.pickupAt', { store: order.pickupStore.name })
              : t(`admin.orders.method.${order.deliveryMethod}`)}
          </span>
        </div>
        <FormAlert message={error} />
        {order.exchangeFor && (
          <p className="text-sm">
            {t(order.heldForReturn ? 'admin.orders.exchangeHeld' : 'admin.orders.exchangeFor')}{' '}
            {canReturns
              ? <Link to={`/admin/returns/${order.exchangeFor}`} className="font-mono font-semibold underline underline-offset-4">{order.exchangeFor}</Link>
              : <span className="font-mono font-semibold">{order.exchangeFor}</span>}
          </p>
        )}
        {!order.heldForReturn && <NextStep order={order} />}
        {Object.values(a).some(Boolean) && (
          <div className="flex flex-wrap gap-3">
            {a.start && (
              <Button loading={action.isPending} icon={<PackageOpen className="size-4" aria-hidden="true" />}
                onClick={() => void run({ kind: 'start' }, t('admin.orders.startedToast'))}>{t('admin.orders.start')}</Button>
            )}
            {a.pack && (
              <Button loading={action.isPending} icon={<PackageCheck className="size-4" aria-hidden="true" />}
                onClick={() => void run({ kind: 'pack' }, t('admin.orders.packedToast'))}>{t('admin.orders.pack')}</Button>
            )}
            {a.ship && (
              <Button icon={<Truck className="size-4" aria-hidden="true" />} onClick={() => setDialog('ship')}>
                {order.shipments.length > 0 ? t('admin.orders.shipAnother') : t('admin.orders.ship')}
              </Button>
            )}
            {a.ready && (
              <Button loading={action.isPending} icon={<Store className="size-4" aria-hidden="true" />}
                onClick={() => void run({ kind: 'ready' }, t('admin.orders.readyToast'))}>{t('admin.orders.ready')}</Button>
            )}
            {a.collect && (
              <Button icon={<UserCheck className="size-4" aria-hidden="true" />} onClick={() => setDialog('collect')}>
                {t('admin.orders.collect')}
              </Button>
            )}
            {a.refund && (
              <Button variant="secondary" icon={<CircleDollarSign className="size-4" aria-hidden="true" />} onClick={() => setDialog('refund')}>
                {t('admin.orders.refund')}
              </Button>
            )}
            {a.cancelItems && (
              <Button variant="ghost" icon={<ListX className="size-4" aria-hidden="true" />} onClick={() => setDialog('cancelItems')}>
                {t('admin.orders.cancelItems')}
              </Button>
            )}
            {a.cancel && (
              <Button variant="ghost" icon={<XCircle className="size-4" aria-hidden="true" />} onClick={() => setDialog('cancel')}>
                {t('admin.orders.cancel')}
              </Button>
            )}
          </div>
        )}
      </Panel>

      <div className="grid gap-6 lg:grid-cols-[minmax(0,2fr)_minmax(0,1fr)] [&>*]:min-w-0">
        <div className="grid content-start gap-6 [&>*]:min-w-0">
          <ItemsPanel order={order} />
          {order.shipments.length > 0 && (
            <ShipmentsPanel order={order} busy={action.isPending}
              onStatus={(shipmentId, status) => void run({ kind: 'shipment', shipmentId, status },
                status === 'DELIVERED' ? t('admin.orders.deliveredToast') : t('admin.orders.outToast'))} />
          )}
          {order.refunds.length > 0 && <RefundsPanel order={order} />}
        </div>
        <div className="grid content-start gap-6 [&>*]:min-w-0">
          <CustomerPanel order={order} />
          {a.note && <NotesPanel order={order} />}
          <TimelinePanel order={order} />
        </div>
      </div>

      {dialog === 'ship' && <ShipDialog order={order} onClose={() => setDialog(null)} />}
      {dialog === 'refund' && <RefundDialog order={order} onClose={() => setDialog(null)} />}
      {dialog === 'cancel' && <CancelDialog order={order} onClose={() => setDialog(null)} />}
      {dialog === 'cancelItems' && <CancelItemsDialog order={order} onClose={() => setDialog(null)} />}
      {dialog === 'collect' && <CollectDialog order={order} onClose={() => setDialog(null)} />}
    </>
  );
}

/** A sentence saying what the order is waiting for, so new staff know which button comes next. */
function NextStep({ order }: { order: AdminOrder }) {
  const { t } = useTranslation();
  const steps = {
    CONFIRMED: 'CONFIRMED',
    PROCESSING: 'PROCESSING',
    PACKED: order.deliveryMethod === 'PICKUP' ? 'PACKED_PICKUP' : 'PACKED',
    READY_FOR_PICKUP: 'READY_FOR_PICKUP',
    SHIPPED: 'SHIPPED',
    OUT_FOR_DELIVERY: 'SHIPPED',
  } as const;
  if (!(order.status in steps)) return null;
  const step = steps[order.status as keyof typeof steps];
  return <p className="text-sm">{t(`admin.orders.next.${step}`, { units: unitsLeft(order.items) })}</p>;
}

function ItemsPanel({ order }: { order: AdminOrder }) {
  const { t } = useTranslation();
  const showShipped = order.deliveryMethod !== 'PICKUP' && order.shipments.length > 0;
  return (
    <Panel>
      <div className="overflow-x-auto" tabIndex={0} role="region" aria-label={t('admin.orders.items')}>
        <table className="w-full min-w-[36rem] text-left text-sm">
          <caption className="px-4 pt-4 text-left font-display text-lg font-bold">{t('admin.orders.items')}</caption>
          <thead className="border-b border-line text-steel">
            <tr>
              <th scope="col" className="px-4 py-3 font-semibold">{t('admin.orders.item')}</th>
              <th scope="col" className="px-3 py-3 text-right font-semibold">{t('admin.orders.qty')}</th>
              {showShipped && <th scope="col" className="px-3 py-3 text-right font-semibold">{t('admin.orders.shippedQty')}</th>}
              <th scope="col" className="px-4 py-3 text-right font-semibold">{t('admin.orders.lineTotal')}</th>
            </tr>
          </thead>
          <tbody>
            {order.items.map((item) => (
              <tr key={item.id} className="border-b border-line last:border-0">
                <td className="px-4 py-3">
                  <p className="font-semibold">{item.brandName} {item.productName}</p>
                  <p className="text-steel">{item.colourway} · {item.sizeLabel} · <span className="font-mono">{item.sku}</span></p>
                  {item.cancelledQuantity > 0 && (
                    <p className="font-semibold text-brick">{t('admin.orders.unitsCancelled', { count: item.cancelledQuantity })}</p>
                  )}
                </td>
                <td className="px-3 py-3 text-right tabular-nums">{item.quantity}</td>
                {showShipped && <td className="px-3 py-3 text-right tabular-nums">{item.shipped}</td>}
                <td className="px-4 py-3 text-right tabular-nums">
                  {formatMoney(item.lineTotal)}
                  {item.discount > 0 && <p className="text-steel">{t('admin.orders.saved', { amount: formatMoney(item.discount) })}</p>}
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      <dl className="grid gap-1 border-t border-line p-4 text-sm sm:ml-auto sm:w-80">
        <Row label={t('admin.orders.subtotal')} value={formatMoney(order.subtotal)} />
        {order.promotionName && (order.promotionDiscount ?? 0) > 0 && (
          <Row label={t('admin.orders.promotion', { name: order.promotionName })} value={`−${formatMoney(order.promotionDiscount ?? 0)}`} />
        )}
        {Math.round((order.discount - (order.promotionDiscount ?? 0) - order.rewardDiscount) * 100) / 100 > 0 && (
          <Row label={order.couponCode ? t('admin.orders.discountCode', { code: order.couponCode }) : t('admin.orders.discount')}
            value={`−${formatMoney(Math.round((order.discount - (order.promotionDiscount ?? 0) - order.rewardDiscount) * 100) / 100)}`} />
        )}
        {order.rewardPoints > 0 && (
          <Row label={t('admin.orders.rewardPoints', { points: order.rewardPoints.toLocaleString('en-CA') })} value={`−${formatMoney(order.rewardDiscount)}`} />
        )}
        <Row label={t('admin.orders.shipping')} value={order.shipping > 0 ? formatMoney(order.shipping) : t('admin.orders.free')} />
        {order.taxes.map((tax) => (
          <Row key={tax.type} label={`${tax.type} (${Number((tax.rate * 100).toFixed(3))}%)`}
            value={formatMoney(tax.amount)} />
        ))}
        <Row label={t('admin.orders.total')} value={formatMoney(order.total)} strong />
        {order.pointsEarned !== undefined && (
          <Row label={t('admin.orders.pointsEarned')} value={order.pointsEarned.toLocaleString('en-CA')} />
        )}
        {order.giftCardAmount > 0 && (
          <>
            <Row label={t('admin.orders.giftCard', { last4: order.giftCardLast4 ?? '' })} value={formatMoney(order.giftCardAmount)} />
            <Row label={t('admin.orders.paidByCard')} value={formatMoney(Math.round((order.total - order.giftCardAmount) * 100) / 100)} />
          </>
        )}
        {order.refundedTotal > 0 && (
          <>
            <Row label={t('admin.orders.refunded')} value={`−${formatMoney(order.refundedTotal)}`} />
            <Row label={t('admin.orders.kept')} value={formatMoney(order.total - order.refundedTotal)} strong />
          </>
        )}
      </dl>
    </Panel>
  );
}

function Row({ label, value, strong = false }: { label: string; value: string; strong?: boolean }) {
  return (
    <div className={`flex justify-between gap-4 ${strong ? 'font-semibold' : ''}`}>
      <dt>{label}</dt>
      <dd className="tabular-nums">{value}</dd>
    </div>
  );
}

function ShipmentsPanel({ order, busy, onStatus }: {
  order: AdminOrder; busy: boolean; onStatus: (id: number, status: 'OUT_FOR_DELIVERY' | 'DELIVERED') => void;
}) {
  const { t } = useTranslation();
  return (
    <Panel className="grid gap-4 p-4">
      <h2 className="font-display text-lg font-bold">{t('admin.orders.boxes', { count: order.shipments.length })}</h2>
      <ol className="grid gap-4">
        {order.shipments.map((box, index) => (
          <li key={box.id} className="grid gap-2 rounded-card border border-line p-4 text-sm">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <p className="font-semibold">{t('admin.orders.boxN', { n: index + 1 })} · {box.carrierName}</p>
              <Badge tone={box.status === 'DELIVERED' ? 'success' : 'neutral'}>{t(`orders.shipmentStatus.${box.status}`)}</Badge>
            </div>
            <p>
              {t('admin.orders.tracking')}{' '}
              {box.trackingUrl ? (
                <a href={box.trackingUrl} target="_blank" rel="noopener noreferrer" className="inline-flex items-center gap-1 font-mono font-semibold underline">
                  {box.trackingNumber}
                  <ExternalLink className="size-3.5" aria-hidden="true" />
                  <span className="sr-only">{t('admin.opensNewTab')}</span>
                </a>
              ) : <span className="font-mono font-semibold">{box.trackingNumber}</span>}
            </p>
            <p className="text-steel">
              {t('admin.orders.shippedBy', { when: formatDateTime(box.shippedAt), who: box.createdBy ?? '—' })}
              {box.deliveredAt && <> · {t('admin.orders.deliveredOn', { when: formatDateTime(box.deliveredAt) })}</>}
            </p>
            <ul className="list-inside list-disc">
              {box.items.map((item) => (
                <li key={item.itemId}>{item.quantity} × {item.productName} · {item.sizeLabel}</li>
              ))}
            </ul>
            {order.actions.shipmentStatus && box.status !== 'DELIVERED' && (
              <div className="flex flex-wrap gap-3">
                {box.status === 'SHIPPED' && (
                  <Button size="sm" variant="secondary" disabled={busy} onClick={() => onStatus(box.id, 'OUT_FOR_DELIVERY')}>
                    {t('admin.orders.markOut')}
                  </Button>
                )}
                <Button size="sm" variant="secondary" disabled={busy} onClick={() => onStatus(box.id, 'DELIVERED')}>
                  {t('admin.orders.markDelivered')}
                </Button>
              </div>
            )}
          </li>
        ))}
      </ol>
    </Panel>
  );
}

function RefundsPanel({ order }: { order: AdminOrder }) {
  const { t } = useTranslation();
  const { data: session } = useSession();
  const action = useOrderAction(order.orderNumber);
  const canRetry = hasPermission(session?.user, 'refund.issue');

  const retry = async (refundId: number) => {
    try {
      await action.mutateAsync({ kind: 'retryRefund', refundId });
      toast.success(t('admin.orders.refundRetried'));
    } catch (e) {
      toast.error(orderErrorMessage(t, e));
    }
  };
  return (
    <Panel className="grid gap-3 p-4">
      <h2 className="font-display text-lg font-bold">{t('admin.orders.refunds')}</h2>
      <ul className="grid gap-3 text-sm">
        {order.refunds.map((refund) => (
          <li key={refund.id} className="flex flex-wrap items-start justify-between gap-2 border-b border-line pb-3 last:border-0 last:pb-0">
            <div>
              <p className="font-semibold">{formatMoney(refund.amount)} · {t(`admin.refundReason.${refund.reason}`)}</p>
              {refund.giftCardAmount > 0 && (
                <p className="text-steel">{refund.giftCardAmount >= refund.amount
                  ? t('admin.orders.refundAllToGiftCard')
                  : t('admin.orders.refundSplit', { card: formatMoney(Math.round((refund.amount - refund.giftCardAmount) * 100) / 100), gift: formatMoney(refund.giftCardAmount) })}</p>
              )}
              {refund.note && <p>{refund.note}</p>}
              <p className="text-steel">{formatDateTime(refund.createdAt)} · {refund.createdBy ?? '—'}</p>
              {refund.status === 'FAILED' && (
                <div className="mt-2 grid justify-items-start gap-2">
                  <p className="text-brick">{t('admin.orders.refundFailedHint')}</p>
                  {canRetry && (
                    <Button type="button" variant="secondary" disabled={action.isPending} onClick={() => void retry(refund.id)}>
                      {t('admin.orders.refundRetry')}
                    </Button>
                  )}
                </div>
              )}
            </div>
            <Badge tone={refund.status === 'SUCCEEDED' ? 'success' : refund.status === 'FAILED' ? 'sale' : 'accent'}>{t(`admin.refundStatus.${refund.status}`)}</Badge>
          </li>
        ))}
      </ul>
    </Panel>
  );
}

function CustomerPanel({ order }: { order: AdminOrder }) {
  const { t } = useTranslation();
  const { data: session } = useSession();
  const c = order.customer;
  const linkCustomer = c.userId !== undefined && hasPermission(session?.user, 'customer.manage');
  return (
    <Panel className="grid gap-4 p-4 text-sm">
      <div>
        <h2 className="font-display text-lg font-bold">{t('admin.orders.customer')}</h2>
        <p className="mt-2 font-semibold">
          {linkCustomer
            ? <Link to={`/admin/customers/${c.userId}`} className="hover:underline">{c.firstName} {c.lastName}</Link>
            : <>{c.firstName} {c.lastName}</>}
          {c.userId === undefined && <span className="ml-2 font-normal text-steel">({t('admin.orders.guest')})</span>}
        </p>
        <p>{c.email}</p>
        {c.phone && <p>{c.phone}</p>}
      </div>
      <div>
        <h3 className="flex items-center gap-1 font-semibold">
          <MapPin className="size-4" aria-hidden="true" />
          {order.deliveryMethod === 'PICKUP' ? t('admin.orders.pickupStore') : t('admin.orders.shipTo')}
        </h3>
        {order.deliveryMethod === 'PICKUP' && order.pickupStore ? (
          <p>{order.pickupStore.name}, {order.pickupStore.city}</p>
        ) : (
          <address className="not-italic">
            {order.shippingAddress.map((line) => <p key={line}>{line}</p>)}
          </address>
        )}
      </div>
    </Panel>
  );
}

function NotesPanel({ order }: { order: AdminOrder }) {
  const { t } = useTranslation();
  const action = useOrderAction(order.orderNumber);
  const [body, setBody] = useState('');
  const [error, setError] = useState<string | null>(null);
  return (
    <Panel className="grid gap-3 p-4">
      <h2 className="font-display text-lg font-bold">{t('admin.orders.notes')}</h2>
      <p className="text-sm text-steel">{t('admin.orders.notesHint')}</p>
      {order.notes.length > 0 && (
        <ul className="grid gap-3 text-sm">
          {order.notes.map((note) => (
            <li key={note.id} className="border-l-2 border-line pl-3">
              <p className="whitespace-pre-line">{note.body}</p>
              <p className="text-steel">{note.author ?? '—'} · {formatDateTime(note.createdAt)}</p>
            </li>
          ))}
        </ul>
      )}
      <form noValidate className="grid gap-3" onSubmit={(event) => {
        event.preventDefault();
        setError(null);
        if (!body.trim()) {
          setError(t('admin.orders.noteRequired'));
          return;
        }
        action.mutate({ kind: 'note', body: body.trim() }, {
          onSuccess: () => {
            setBody('');
            toast.success(t('admin.orders.noteAdded'));
          },
          onError: (e) => setError(orderErrorMessage(t, e)),
        });
      }}>
        <TextAreaField label={t('admin.orders.addNote')} rows={3} maxLength={1000} value={body} error={error ?? undefined}
          onChange={(e) => setBody(e.target.value)} />
        <Button type="submit" variant="secondary" loading={action.isPending} className="justify-self-start">
          {t('admin.orders.saveNote')}
        </Button>
      </form>
    </Panel>
  );
}

function TimelinePanel({ order }: { order: AdminOrder }) {
  const { t } = useTranslation();
  const events = [...order.history].reverse();
  return (
    <Panel className="grid gap-3 p-4">
      <h2 className="font-display text-lg font-bold">{t('admin.orders.timeline')}</h2>
      <ol className="grid gap-3 text-sm">
        {events.map((event, index) => (
          <li key={`${event.at}-${index}`} className="border-l-2 border-line pl-3">
            <p className="font-semibold">
              {event.field === 'PAYMENT' ? t(`orders.payment.${event.toStatus as PaymentStatus}`) : t(`orders.status.${event.toStatus as OrderStatus}`)}
            </p>
            {event.note && <p>{event.note}</p>}
            <p className="text-steel">{formatDateTime(event.at)}{event.by && ` · ${event.by}`}</p>
          </li>
        ))}
      </ol>
    </Panel>
  );
}

// ------------------------------------------------------------------ dialogs

function DialogButtons({ onClose, busy, submit, disabled = false, form }: {
  onClose: () => void; busy: boolean; submit: string; disabled?: boolean; form: string;
}) {
  const { t } = useTranslation();
  return (
    <div className="flex flex-wrap justify-end gap-3">
      <Button variant="ghost" onClick={onClose}>{t('common.cancel')}</Button>
      <Button type="submit" form={form} loading={busy} disabled={disabled}>{submit}</Button>
    </div>
  );
}

function ShipDialog({ order, onClose }: { order: AdminOrder; onClose: () => void }) {
  const { t } = useTranslation();
  const action = useOrderAction(order.orderNumber);
  const open = order.items.filter((item) => item.quantity - item.cancelledQuantity > item.shipped);
  const [carrier, setCarrier] = useState<Carrier>('CANADA_POST');
  const [tracking, setTracking] = useState('');
  const [url, setUrl] = useState('');
  const [units, setUnits] = useState<Record<number, string>>(
    Object.fromEntries(open.map((item) => [item.id, String(item.quantity - item.cancelledQuantity - item.shipped)])));
  const [errors, setErrors] = useState<{ tracking?: string; url?: string; items?: string }>({});
  const [formError, setFormError] = useState<string | null>(null);

  const submit = async () => {
    const next: typeof errors = {};
    if (!TRACKING_NUMBER.test(tracking.trim())) next.tracking = t('admin.orders.trackingInvalid');
    if (carrier === 'OTHER' && !/^https:\/\/\S+$/.test(url.trim())) next.url = t('admin.orders.urlRequired');
    else if (url.trim() && !/^https:\/\/\S+$/.test(url.trim())) next.url = t('admin.orders.urlInvalid');
    const items = open
      .map((item) => ({ itemId: item.id, quantity: Number(units[item.id]) || 0, max: item.quantity - item.cancelledQuantity - item.shipped }))
      .filter((line) => line.quantity !== 0);
    if (items.length === 0) next.items = t('admin.orders.chooseItems');
    else if (items.some((line) => !Number.isInteger(line.quantity) || line.quantity < 0 || line.quantity > line.max)) {
      next.items = t('admin.orders.itemsInvalid');
    }
    setErrors(next);
    if (Object.keys(next).length > 0) return;
    setFormError(null);
    try {
      await action.mutateAsync({ kind: 'ship', input: {
        carrier, trackingNumber: tracking.trim(), trackingUrl: url.trim() || undefined,
        items: items.map(({ itemId, quantity }) => ({ itemId, quantity })),
      } });
      toast.success(t('admin.orders.shippedToast'));
      onClose();
    } catch (e) {
      setFormError(orderErrorMessage(t, e));
    }
  };

  return (
    <Dialog open onClose={onClose} title={t('admin.orders.shipTitle')} description={t('admin.orders.shipIntro')}
      footer={<DialogButtons onClose={onClose} busy={action.isPending} submit={t('admin.orders.confirmShip')} form="ship-form" />}>
      <form id="ship-form" noValidate className="grid gap-4 [&>*]:min-w-0" onSubmit={(event) => { event.preventDefault(); void submit(); }}>
        <FormAlert message={formError} />
        <SelectField label={t('admin.orders.carrier')} value={carrier} onChange={(e) => setCarrier(e.target.value as Carrier)}
          options={CARRIERS.map((c) => ({ value: c, label: t(`admin.carrier.${c}`) }))} />
        <TextField label={t('admin.orders.trackingNumber')} required value={tracking} error={errors.tracking}
          autoComplete="off" spellCheck={false} onChange={(e) => setTracking(e.target.value)} />
        <TextField label={t('admin.orders.trackingUrl')} type="url" required={carrier === 'OTHER'} value={url} error={errors.url}
          hint={carrier === 'OTHER' ? t('admin.orders.trackingUrlOther') : t('admin.orders.trackingUrlHint')}
          onChange={(e) => setUrl(e.target.value)} />
        <fieldset className="grid gap-2" aria-describedby={errors.items ? 'ship-items-error' : undefined}>
          <legend className="mb-1 font-semibold">{t('admin.orders.inThisBox')}</legend>
          {open.map((item) => (
            <div key={item.id} className="flex items-center justify-between gap-3 text-sm">
              <label htmlFor={`ship-${item.id}`} className="min-w-0">
                <span className="block font-semibold">{item.productName}</span>
                <span className="block text-steel">{item.sizeLabel} · {t('admin.orders.leftToShip', { count: item.quantity - item.cancelledQuantity - item.shipped })}</span>
              </label>
              <input id={`ship-${item.id}`} type="number" inputMode="numeric" min={0} max={item.quantity - item.cancelledQuantity - item.shipped}
                value={units[item.id] ?? ''} onChange={(e) => setUnits({ ...units, [item.id]: e.target.value })}
                className="h-11 w-20 shrink-0 rounded-control border border-line bg-paper px-3 hover:border-steel" />
            </div>
          ))}
          {errors.items && <p id="ship-items-error" className="text-sm font-medium text-brick">{errors.items}</p>}
        </fieldset>
      </form>
    </Dialog>
  );
}

function RefundDialog({ order, onClose }: { order: AdminOrder; onClose: () => void }) {
  const { t } = useTranslation();
  const action = useOrderAction(order.orderNumber);
  // What staff saw when they opened this. It must not follow the page: a second send of the same refund has to be refused.
  const [refundedSoFar] = useState(order.refundedTotal);
  const [picked, setPicked] = useState<Record<number, number>>({});
  const [amount, setAmount] = useState('');
  const [reason, setReason] = useState<RefundReason>('PRICE_ADJUSTMENT');
  const [note, setNote] = useState('');
  const [errors, setErrors] = useState<{ amount?: string; note?: string }>({});
  const [formError, setFormError] = useState<string | null>(null);

  const pick = (itemId: number, units: number) => {
    const next = { ...picked, [itemId]: units };
    setPicked(next);
    const suggestion = suggestedRefund(order, next);
    setAmount(suggestion > 0 ? suggestion.toFixed(2) : '');
  };

  const submit = async () => {
    const value = parseAmount(amount);
    const next: typeof errors = {};
    if (value === null || value <= 0) next.amount = t('admin.orders.amountInvalid');
    else if (value > order.refundable) next.amount = t('admin.orders.amountTooHigh', { max: formatMoney(order.refundable) });
    if (reason === 'OTHER' && !note.trim()) next.note = t('admin.orders.noteForOther');
    setErrors(next);
    if (Object.keys(next).length > 0 || value === null) return;
    setFormError(null);
    const items = Object.entries(picked).filter(([, units]) => units > 0)
      .map(([itemId, quantity]) => ({ itemId: Number(itemId), quantity }));
    try {
      await action.mutateAsync({ kind: 'refund', input: { amount: value, refundedSoFar, reason, note: note.trim() || undefined,
        items: items.length > 0 ? items : undefined } });
      toast.success(t('admin.orders.refundedToast', { amount: formatMoney(value) }));
      onClose();
    } catch (e) {
      setFormError(orderErrorMessage(t, e));
    }
  };

  return (
    <Dialog open onClose={onClose} title={t('admin.orders.refundTitle')}
      description={t('admin.orders.refundIntro', { amount: formatMoney(order.refundable) })}
      footer={<DialogButtons onClose={onClose} busy={action.isPending} submit={t('admin.orders.confirmRefund')} form="refund-form" />}>
      <form id="refund-form" noValidate className="grid gap-4 [&>*]:min-w-0" onSubmit={(event) => { event.preventDefault(); void submit(); }}>
        <FormAlert message={formError} />
        <fieldset className="grid gap-2">
          <legend className="mb-1 font-semibold">{t('admin.orders.refundItems')}</legend>
          <p className="text-sm text-steel">{t('admin.orders.refundItemsHint')}</p>
          {order.items.filter((item) => openUnits(item) > 0).map((item) => (
            <div key={item.id} className="flex items-center justify-between gap-3 text-sm">
              <label htmlFor={`refund-${item.id}`} className="min-w-0">
                <span className="block font-semibold">{item.productName}</span>
                <span className="block text-steel">{item.sizeLabel} · {formatMoney(item.lineTotal / item.quantity)} {t('admin.orders.each')}</span>
              </label>
              <select id={`refund-${item.id}`} value={picked[item.id] ?? 0} onChange={(e) => pick(item.id, Number(e.target.value))}
                className="h-11 w-20 shrink-0 rounded-control border border-line bg-paper px-3 hover:border-steel">
                {Array.from({ length: openUnits(item) + 1 }, (_, n) => <option key={n} value={n}>{n}</option>)}
              </select>
            </div>
          ))}
        </fieldset>
        <TextField label={t('admin.orders.amount')} inputMode="decimal" required value={amount} error={errors.amount}
          hint={t('admin.orders.amountHint', { max: formatMoney(order.refundable) })} onChange={(e) => setAmount(e.target.value)} />
        <SelectField label={t('admin.orders.reason')} value={reason} onChange={(e) => setReason(e.target.value as RefundReason)}
          options={REFUND_REASONS.map((r) => ({ value: r, label: t(`admin.refundReason.${r}`) }))} />
        <TextAreaField label={t('admin.orders.refundNote')} rows={2} maxLength={500} value={note} error={errors.note}
          required={reason === 'OTHER'} hint={t('admin.orders.refundNoteHint')} onChange={(e) => setNote(e.target.value)} />
        <p className="text-sm text-steel">{t('admin.orders.refundStock')}</p>
      </form>
    </Dialog>
  );
}

function CancelDialog({ order, onClose }: { order: AdminOrder; onClose: () => void }) {
  const { t } = useTranslation();
  const action = useOrderAction(order.orderNumber);
  const [reason, setReason] = useState('');
  const [error, setError] = useState<string | undefined>();
  const [formError, setFormError] = useState<string | null>(null);
  const paid = order.paymentStatus === 'PAID' || order.paymentStatus === 'PARTIALLY_REFUNDED';

  const submit = async () => {
    const text = reason.trim();
    if (text.length < 5 || text.length > 300) {
      setError(t('admin.orders.cancelReasonInvalid'));
      return;
    }
    setError(undefined);
    setFormError(null);
    try {
      await action.mutateAsync({ kind: 'cancel', reason: text });
      toast.success(t('admin.orders.cancelledToast', { number: order.orderNumber }));
      onClose();
    } catch (e) {
      setFormError(orderErrorMessage(t, e));
    }
  };

  return (
    <Dialog open onClose={onClose} title={t('admin.orders.cancelTitle', { number: order.orderNumber })}
      description={paid ? t('admin.orders.cancelPaid', { amount: formatMoney(order.refundable) }) : t('admin.orders.cancelUnpaid')}
      footer={<DialogButtons onClose={onClose} busy={action.isPending} submit={t('admin.orders.confirmCancel')} form="cancel-form" />}>
      <form id="cancel-form" noValidate className="grid gap-4" onSubmit={(event) => { event.preventDefault(); void submit(); }}>
        <FormAlert message={formError} />
        <TextAreaField label={t('admin.orders.cancelReason')} required rows={3} maxLength={300} value={reason} error={error}
          hint={t('admin.orders.cancelReasonHint')} onChange={(e) => setReason(e.target.value)} />
      </form>
    </Dialog>
  );
}

function CollectDialog({ order, onClose }: { order: AdminOrder; onClose: () => void }) {
  const { t } = useTranslation();
  const action = useOrderAction(order.orderNumber);
  const [checked, setChecked] = useState(false);
  const [formError, setFormError] = useState<string | null>(null);

  const submit = async () => {
    setFormError(null);
    try {
      await action.mutateAsync({ kind: 'collect' });
      toast.success(t('admin.orders.collectedToast', { number: order.orderNumber }));
      onClose();
    } catch (e) {
      setFormError(orderErrorMessage(t, e));
    }
  };

  return (
    <Dialog open onClose={onClose} title={t('admin.orders.collectTitle')}
      description={t('admin.orders.collectIntro', { name: `${order.customer.firstName} ${order.customer.lastName}` })}
      footer={<DialogButtons onClose={onClose} busy={action.isPending} submit={t('admin.orders.confirmCollect')}
        disabled={!checked} form="collect-form" />}>
      <form id="collect-form" noValidate className="grid gap-4" onSubmit={(event) => { event.preventDefault(); void submit(); }}>
        <FormAlert message={formError} />
        <ul className="list-inside list-disc text-sm">
          {order.items.filter((item) => openUnits(item) > 0)
            .map((item) => <li key={item.id}>{openUnits(item)} × {item.productName} · {item.sizeLabel}</li>)}
        </ul>
        <Checkbox label={t('admin.orders.identityChecked')} checked={checked} onChange={(e) => setChecked(e.target.checked)} />
      </form>
    </Dialog>
  );
}

/** Cancel some units of an order not yet packed: they go back in stock and their share is refunded. */
function CancelItemsDialog({ order, onClose }: { order: AdminOrder; onClose: () => void }) {
  const { t } = useTranslation();
  const action = useOrderAction(order.orderNumber);
  const open = order.items.filter((item) => item.quantity - item.cancelledQuantity > 0);
  const [units, setUnits] = useState<Record<number, string>>({});
  const [reason, setReason] = useState('');
  const [reasonError, setReasonError] = useState<string | undefined>();
  const [formError, setFormError] = useState<string | null>(null);

  const submit = async () => {
    const items = open
      .map((item) => ({ itemId: item.id, quantity: Number(units[item.id]) || 0, max: item.quantity - item.cancelledQuantity }))
      .filter((line) => line.quantity > 0);
    if (items.length === 0 || items.some((line) => !Number.isInteger(line.quantity) || line.quantity > line.max)) {
      setFormError(t('admin.orders.cancelItemsInvalid'));
      return;
    }
    const text = reason.trim();
    if (text.length < 5 || text.length > 300) {
      setReasonError(t('admin.orders.cancelReasonInvalid'));
      return;
    }
    setReasonError(undefined);
    setFormError(null);
    try {
      await action.mutateAsync({ kind: 'cancelItems', items: items.map(({ itemId, quantity }) => ({ itemId, quantity })), reason: text });
      toast.success(t('admin.orders.cancelItemsToast'));
      onClose();
    } catch (e) {
      setFormError(orderErrorMessage(t, e));
    }
  };

  return (
    <Dialog open onClose={onClose} title={t('admin.orders.cancelItemsTitle')} description={t('admin.orders.cancelItemsIntro')}
      footer={<DialogButtons onClose={onClose} busy={action.isPending} submit={t('admin.orders.confirmCancelItems')} form="cancel-items-form" />}>
      <form id="cancel-items-form" noValidate className="grid gap-4" onSubmit={(event) => { event.preventDefault(); void submit(); }}>
        <FormAlert message={formError} />
        <ul className="grid gap-3">
          {open.map((item) => (
            <li key={item.id} className="flex items-center justify-between gap-3 text-sm">
              <label htmlFor={`cancel-${item.id}`}>
                <span className="block font-semibold">{item.brandName} {item.productName}</span>
                <span className="block text-steel">{item.sizeLabel} · {t('admin.orders.unitsOpen', { count: item.quantity - item.cancelledQuantity })}</span>
              </label>
              <input id={`cancel-${item.id}`} type="number" inputMode="numeric" min={0} max={item.quantity - item.cancelledQuantity}
                value={units[item.id] ?? ''} placeholder="0" onChange={(e) => setUnits({ ...units, [item.id]: e.target.value })}
                className="h-11 w-20 rounded-control border border-line px-3 text-right" />
            </li>
          ))}
        </ul>
        <TextAreaField label={t('admin.orders.cancelReason')} required rows={3} maxLength={300} value={reason} error={reasonError}
          hint={t('admin.orders.cancelReasonHint')} onChange={(e) => setReason(e.target.value)} />
      </form>
    </Dialog>
  );
}
