import { useState } from 'react';
import { Link, useParams } from 'react-router';
import { useTranslation } from 'react-i18next';
import { ChevronRight, Package, RotateCcw, Star } from 'lucide-react';
import { Badge } from '@/components/ui/Badge';
import { Button } from '@/components/ui/Button';
import { buttonClasses } from '@/components/ui/buttonStyles';
import { EmptyState, ErrorState, Skeleton } from '@/components/ui/States';
import { usePageTitle } from '@/lib/usePageTitle';
import { errorMessage } from '@/features/auth/formErrors';
import { formatPrice } from '@/features/catalog/format';
import { OrderDetailView } from '@/features/orders/OrderDetailView';
import { formatDate, mayReturn, statusTone } from '@/features/orders/format';
import { downloadAccountInvoice, useCancelOrder, useOrder, useOrders } from '@/features/orders/queries';
import { useMyReviews } from '@/features/reviews/queries';
import { Stars } from '@/features/reviews/Stars';

/** /account/orders: the customer's orders, newest first. */
export function OrdersPage() {
  const { t } = useTranslation();
  usePageTitle(t('orders.title'));
  const [page, setPage] = useState(1);
  const orders = useOrders(page);

  if (orders.isPending) {
    return <div aria-busy="true" className="flex flex-col gap-3"><Skeleton className="h-8 w-48" /><Skeleton className="h-24" /><Skeleton className="h-24" /></div>;
  }
  if (orders.isError) {
    return <ErrorState title={t('errors.loadFailed')} body={errorMessage(t, orders.error)} onRetry={() => void orders.refetch()} />;
  }
  const data = orders.data;
  const pages = Math.max(1, Math.ceil(data.total / data.pageSize));
  return (
    <section aria-labelledby="orders-heading" className="flex flex-col gap-6">
      <h1 id="orders-heading" className="text-2xl">{t('orders.title')}</h1>
      {data.items.length === 0 ? (
        <EmptyState icon={<Package aria-hidden="true" className="size-8" />} title={t('orders.emptyTitle')} body={t('orders.emptyBody')}
          action={<Link to="/new-arrivals" className={buttonClasses('primary')}>{t('bag.browse')}</Link>} />
      ) : (
        <>
          <ul className="flex flex-col divide-y divide-line border-y border-line">
            {data.items.map((o) => (
              <li key={o.orderNumber}>
                <Link to={`/account/orders/${o.orderNumber}`}
                  className="flex items-center gap-4 py-4 hover:bg-offwhite focus-visible:bg-offwhite sm:px-2">
                  <div className="flex min-w-0 flex-1 flex-col gap-1">
                    <p className="font-semibold">{o.orderNumber}</p>
                    <p className="truncate text-sm text-steel">
                      {formatDate(o.createdAt)} · {t('orders.itemCount', { count: o.itemCount })}
                      {o.firstItem ? ` · ${o.firstItem}` : ''}
                    </p>
                  </div>
                  <div className="flex flex-col items-end gap-1">
                    <Badge tone={statusTone(o.status)}>{t(`orders.status.${o.status}`)}</Badge>
                    <span className="text-sm font-semibold">{formatPrice(o.total)}</span>
                  </div>
                  <ChevronRight aria-hidden="true" className="size-5 shrink-0 text-steel" />
                </Link>
              </li>
            ))}
          </ul>
          {pages > 1 && (
            <nav aria-label={t('orders.pagination')} className="flex items-center justify-between gap-3">
              <Button variant="secondary" disabled={page <= 1} onClick={() => setPage(page - 1)}>{t('orders.previous')}</Button>
              <span className="text-sm text-steel">{t('orders.pageOf', { page, pages })}</span>
              <Button variant="secondary" disabled={page >= pages} onClick={() => setPage(page + 1)}>{t('orders.next')}</Button>
            </nav>
          )}
        </>
      )}
    </section>
  );
}

/** /account/orders/:orderNumber */
export function OrderPage() {
  const { t } = useTranslation();
  const { orderNumber = '' } = useParams();
  usePageTitle(t('orders.order', { number: orderNumber }));
  const order = useOrder(orderNumber);
  const cancel = useCancelOrder(orderNumber);

  if (order.isPending) {
    return <div aria-busy="true" className="flex flex-col gap-3"><Skeleton className="h-10 w-64" /><Skeleton className="h-48" /></div>;
  }
  if (order.isError) {
    return (
      <ErrorState title={t('orders.notFound')} body={errorMessage(t, order.error)}
        onRetry={() => void order.refetch()} />
    );
  }
  return (
    <div className="flex flex-col gap-4">
      <Link to="/account/orders" className="text-sm font-semibold underline underline-offset-4">{t('orders.back')}</Link>
      <OrderDetailView order={order.data} onCancel={() => cancel.mutateAsync()} cancelling={cancel.isPending}
        onInvoice={() => downloadAccountInvoice(orderNumber)}
        extraActions={mayReturn(order.data) && (
          <Link to={`/account/orders/${orderNumber}/return`} className={buttonClasses('secondary')}>
            <RotateCcw aria-hidden="true" className="size-4" />{t('returns.start')}
          </Link>
        )} />
    </div>
  );
}

/** /account/reviews: the customer's reviews, with moderation state. */
export function MyReviewsPage() {
  const { t } = useTranslation();
  usePageTitle(t('reviews.mine'));
  const reviews = useMyReviews();
  if (reviews.isPending) return <div aria-busy="true"><Skeleton className="h-24" /></div>;
  if (reviews.isError) {
    return <ErrorState title={t('errors.loadFailed')} body={errorMessage(t, reviews.error)} onRetry={() => void reviews.refetch()} />;
  }
  return (
    <section aria-labelledby="my-reviews" className="flex flex-col gap-6">
      <h1 id="my-reviews" className="text-2xl">{t('reviews.mine')}</h1>
      {reviews.data.length === 0 ? (
        <EmptyState icon={<Star aria-hidden="true" className="size-8" />} title={t('reviews.mineEmptyTitle')} body={t('reviews.mineEmptyBody')}
          action={<Link to="/account/orders" className={buttonClasses('primary')}>{t('orders.title')}</Link>} />
      ) : (
        <ul className="flex flex-col divide-y divide-line border-y border-line">
          {reviews.data.map((r) => (
            <li key={r.id} className="flex flex-col gap-2 py-4">
              <div className="flex flex-wrap items-center justify-between gap-2">
                <p className="font-semibold">
                  {r.productSlug ? <Link to={`/products/${r.productSlug}#reviews`} className="hover:underline">{r.productName}</Link> : r.productName}
                </p>
                {r.status === 'HIDDEN' ? <Badge tone="sale">{t('reviews.hidden')}</Badge> : <Badge tone="success">{t('reviews.published')}</Badge>}
              </div>
              <Stars value={r.rating} />
              <p className="font-semibold">{r.title}</p>
              <p className="whitespace-pre-line text-sm text-steel">{r.body}</p>
              {r.hiddenReason && <p className="text-sm font-semibold text-brick">{t('reviews.hiddenReason', { reason: r.hiddenReason })}</p>}
            </li>
          ))}
        </ul>
      )}
    </section>
  );
}
