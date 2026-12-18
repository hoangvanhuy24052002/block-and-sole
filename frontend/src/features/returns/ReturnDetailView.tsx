import type { ReactNode } from 'react';
import { Link } from 'react-router';
import { useTranslation } from 'react-i18next';
import { Badge } from '@/components/ui/Badge';
import { formatPrice } from '@/features/catalog/format';
import { formatDate } from '@/features/orders/format';
import { returnTone } from './format';
import type { ReturnView } from './types';

/**
 * One return as the customer sees it: what to do next, the items with the inspection outcome, the refund, and
 * the history. {@code orderLink}: link the order number (signed-in customers); guests see it as text.
 */
export function ReturnDetailView({ view, orderLink }: { view: ReturnView; orderLink: boolean }) {
  const { t } = useTranslation();
  const exchange = view.type === 'EXCHANGE';
  return (
    <div className="flex flex-col gap-8">
      <header>
        <h1 className="font-wide text-2xl md:text-3xl">
          {t(exchange ? 'returns.exchangeTitle' : 'returns.returnTitle', { number: view.returnNumber })}
        </h1>
        <p className="mt-1 text-sm text-steel">
          {t('returns.forOrder')}{' '}
          {orderLink
            ? <Link to={`/account/orders/${view.orderNumber}`} className="font-semibold underline underline-offset-4">{view.orderNumber}</Link>
            : <span className="font-semibold">{view.orderNumber}</span>}
          {' · '}{t('returns.requestedOn', { date: formatDate(view.createdAt) })}
        </p>
        <div className="mt-3 flex flex-wrap gap-2">
          <Badge tone={returnTone(view.status)}>{t(`returns.status.${view.status}`)}</Badge>
          <Badge>{t(`returns.type.${view.type}`)}</Badge>
          <Badge>{t(`returns.method.${view.method}`)}</Badge>
        </div>
      </header>

      <NextStep view={view} />

      <div className="grid items-start gap-8 lg:grid-cols-[1fr_20rem]">
        <section aria-labelledby="return-items" className="flex flex-col gap-3">
          <h2 id="return-items" className="text-xl font-bold">{t('returns.items')}</h2>
          <ul className="flex flex-col divide-y divide-line border-y border-line">
            {view.items.map((item) => (
              <li key={item.id} className="flex flex-col gap-1 py-4 text-sm sm:flex-row sm:justify-between">
                <div>
                  <p className="font-semibold">{item.brand} {item.name}</p>
                  <p className="text-steel">
                    {item.colourway} · {t('bag.size', { size: item.size })} · {t('orders.qty', { count: item.quantity })}
                  </p>
                  {item.exchangeSize && <p className="text-steel">{t('returns.newSize', { size: item.exchangeSize })}</p>}
                  {item.condition === 'REFUSED' && (
                    <p className="font-semibold text-brick">{t('returns.refused', { note: item.inspectionNote ?? '' })}</p>
                  )}
                  {item.refundNote && <p className="text-steel">{item.refundNote}</p>}
                </div>
                {item.refundAmount !== undefined && !exchange && (
                  <p className="font-semibold">{formatPrice(item.refundAmount)}</p>
                )}
              </li>
            ))}
          </ul>
        </section>

        <aside aria-labelledby="return-summary" className="flex flex-col gap-3 rounded-card bg-offwhite p-6 text-sm">
          <h2 id="return-summary" className="text-lg font-bold">{t('returns.summary')}</h2>
          <dl className="flex flex-col gap-2">
            <div className="flex justify-between gap-4"><dt>{t('returns.form.reason')}</dt><dd className="text-right font-semibold">{t(`returns.reason.${view.reason}`)}</dd></div>
            {view.comment && <div className="flex flex-col gap-1"><dt>{t('returns.form.comment')}</dt><dd className="text-steel">{view.comment}</dd></div>}
            {view.refundAmount !== undefined && (
              <div className="flex justify-between gap-4 border-t border-line pt-3 text-base">
                <dt className="font-semibold">{t('returns.refunded')}</dt>
                <dd className="font-bold">{formatPrice(view.refundAmount)}</dd>
              </div>
            )}
            {view.deliveryRefunded && <p className="text-steel">{t('returns.deliveryIncluded')}</p>}
          </dl>
        </aside>
      </div>

      <section aria-labelledby="return-history" className="flex flex-col gap-3">
        <h2 id="return-history" className="text-xl font-bold">{t('orders.timeline')}</h2>
        <ol className="flex flex-col gap-3 border-l-2 border-line pl-4">
          {view.history.map((h, i) => (
            <li key={`${h.status}-${i}`} className="text-sm">
              <p className="font-semibold">{t(`returns.status.${h.status}`)}</p>
              <p className="text-steel">
                <time dateTime={h.at}>{formatDate(h.at, true)}</time>
                {h.note ? ` · ${h.note}` : ''}
              </p>
            </li>
          ))}
        </ol>
      </section>
    </div>
  );
}

function NextStep({ view }: { view: ReturnView }) {
  const { t } = useTranslation();
  const exchange = view.type === 'EXCHANGE';
  let body: ReactNode;
  switch (view.status) {
    case 'REQUESTED':
      body = <p>{t('returns.next.REQUESTED')}</p>;
      break;
    case 'APPROVED':
      body = (
        <>
          {view.method === 'MAIL' ? (
            <>
              <p>{t('returns.next.mail', { number: view.returnNumber })}</p>
              {view.returnAddress
                ? <p className="mt-2 whitespace-pre-line font-semibold">{view.returnAddress}</p>
                : <p className="mt-2">{t('returns.next.mailNoAddress')}</p>}
            </>
          ) : (
            <p>{t('returns.next.store', { number: view.returnNumber })}</p>
          )}
          {exchange && view.replacementOrderNumber && (
            <p className="mt-2">{t('returns.next.held', { order: view.replacementOrderNumber })}</p>
          )}
        </>
      );
      break;
    case 'REJECTED':
      body = <p>{t('returns.next.REJECTED', { reason: view.decisionNote ?? '' })}</p>;
      break;
    case 'RECEIVED':
      body = <p>{t('returns.next.RECEIVED')}</p>;
      break;
    case 'COMPLETED':
      body = exchange
        ? <p>{t('returns.next.exchangeDone', { order: view.replacementOrderNumber ?? '' })}</p>
        : <p>{t('returns.next.refundDone', { amount: formatPrice(view.refundAmount ?? 0) })}</p>;
      break;
  }
  return (
    <section aria-labelledby="return-next" role="status" className="rounded-card border border-line p-4 text-sm">
      <h2 id="return-next" className="mb-1 font-bold">{t('returns.nextTitle')}</h2>
      {body}
    </section>
  );
}
