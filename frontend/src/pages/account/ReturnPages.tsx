import { useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router';
import { useTranslation } from 'react-i18next';
import { RotateCcw } from 'lucide-react';
import { Button } from '@/components/ui/Button';
import { buttonClasses } from '@/components/ui/buttonStyles';
import { EmptyState, ErrorState, Skeleton } from '@/components/ui/States';
import { toast } from '@/components/ui/toast-store';
import { usePageTitle } from '@/lib/usePageTitle';
import { errorMessage } from '@/features/auth/formErrors';
import { ReturnDetailView } from '@/features/returns/ReturnDetailView';
import { ReturnList } from '@/features/returns/ReturnList';
import { ReturnRequestForm } from '@/features/returns/ReturnRequestForm';
import { useRequestReturn, useReturn, useReturnOptions, useReturns } from '@/features/returns/queries';

/** /account/returns: the customer's returns and exchanges, newest first. */
export function ReturnsPage() {
  const { t } = useTranslation();
  usePageTitle(t('returns.title'));
  const [page, setPage] = useState(1);
  const returns = useReturns(page);

  if (returns.isPending) {
    return <div aria-busy="true" className="flex flex-col gap-3"><Skeleton className="h-8 w-48" /><Skeleton className="h-24" /></div>;
  }
  if (returns.isError) {
    return <ErrorState title={t('errors.loadFailed')} body={errorMessage(t, returns.error)} onRetry={() => void returns.refetch()} />;
  }
  const data = returns.data;
  const pages = Math.max(1, Math.ceil(data.total / data.pageSize));
  return (
    <section aria-labelledby="returns-heading" className="flex flex-col gap-6">
      <div>
        <h1 id="returns-heading" className="text-2xl">{t('returns.title')}</h1>
        <p className="mt-1 text-sm text-steel">{t('returns.intro')}</p>
      </div>
      {data.items.length === 0 ? (
        <EmptyState icon={<RotateCcw aria-hidden="true" className="size-8" />} title={t('returns.emptyTitle')} body={t('returns.emptyBody')}
          action={<Link to="/account/orders" className={buttonClasses('primary')}>{t('orders.title')}</Link>} />
      ) : (
        <>
          <ReturnList items={data.items} />
          {pages > 1 && (
            <nav aria-label={t('returns.pagination')} className="flex items-center justify-between gap-3">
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

/** /account/returns/:returnNumber */
export function AccountReturnPage() {
  const { t } = useTranslation();
  const { returnNumber = '' } = useParams();
  usePageTitle(returnNumber);
  const view = useReturn(returnNumber);
  if (view.isPending) {
    return <div aria-busy="true" className="flex flex-col gap-3"><Skeleton className="h-10 w-64" /><Skeleton className="h-48" /></div>;
  }
  if (view.isError) {
    return <ErrorState title={t('returns.notFound')} body={errorMessage(t, view.error)} onRetry={() => void view.refetch()} />;
  }
  return (
    <div className="flex flex-col gap-4">
      <Link to="/account/returns" className="text-sm font-semibold underline underline-offset-4">{t('returns.back')}</Link>
      <ReturnDetailView view={view.data} orderLink />
    </div>
  );
}

/** /account/orders/:orderNumber/return: pick the units to send back. */
export function RequestReturnPage() {
  const { t } = useTranslation();
  const { orderNumber = '' } = useParams();
  usePageTitle(t('returns.requestTitle'));
  const navigate = useNavigate();
  const options = useReturnOptions(orderNumber);
  const request = useRequestReturn(orderNumber);

  const back = <Link to={`/account/orders/${orderNumber}`} className="text-sm font-semibold underline underline-offset-4">{t('returns.backToOrder')}</Link>;
  if (options.isPending) {
    return <div aria-busy="true" className="flex flex-col gap-3"><Skeleton className="h-10 w-64" /><Skeleton className="h-48" /></div>;
  }
  if (options.isError) {
    return <ErrorState title={t('orders.notFound')} body={errorMessage(t, options.error)} onRetry={() => void options.refetch()} />;
  }
  const data = options.data;
  return (
    <div className="flex flex-col gap-6">
      {back}
      <div>
        <h1 className="font-wide text-2xl md:text-3xl">{t('returns.requestTitle')}</h1>
        <p className="mt-1 text-sm text-steel">{t('orders.order', { number: data.orderNumber })}</p>
      </div>
      {data.eligible ? (
        <ReturnRequestForm options={data} submitting={request.isPending} error={request.error}
          onSubmit={(body) => request.mutate(body, {
            onSuccess: (view) => {
              toast.success(t('returns.sent', { number: view.returnNumber }));
              void navigate(`/account/returns/${view.returnNumber}`);
            },
          })} />
      ) : (
        <p role="status" className="rounded-card border border-line p-4 text-sm">{data.notEligibleReason}</p>
      )}
      {data.returns.length > 0 && (
        <section aria-labelledby="order-returns" className="flex flex-col gap-3">
          <h2 id="order-returns" className="text-xl font-bold">{t('returns.onThisOrder')}</h2>
          <ReturnList items={data.returns} />
        </section>
      )}
    </div>
  );
}
