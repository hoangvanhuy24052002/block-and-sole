import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { RotateCcw } from 'lucide-react';
import { z } from 'zod';
import { Button } from '@/components/ui/Button';
import { TextField } from '@/components/ui/Field';
import { toast } from '@/components/ui/toast-store';
import { usePageTitle } from '@/lib/usePageTitle';
import { errorMessage } from '@/features/auth/formErrors';
import { OrderDetailView } from '@/features/orders/OrderDetailView';
import { mayReturn } from '@/features/orders/format';
import { downloadTrackedInvoice, useCancelTrackedOrder, useTrackOrder } from '@/features/orders/queries';
import type { OrderDetail, TrackRequest } from '@/features/orders/types';
import { ReturnDetailView } from '@/features/returns/ReturnDetailView';
import { ReturnList } from '@/features/returns/ReturnList';
import { ReturnRequestForm } from '@/features/returns/ReturnRequestForm';
import { useGuestReturn, useGuestReturnOptions } from '@/features/returns/queries';
import type { ReturnOptions, ReturnView } from '@/features/returns/types';

/**
 * /track-order: anyone with the order number and email (guests included) sees the order, and can ask to
 * return or exchange it once delivered (D41).
 */
export function TrackOrderPage() {
  const { t } = useTranslation();
  usePageTitle(t('track.title'));
  const track = useTrackOrder();
  const cancel = useCancelTrackedOrder();
  const [found, setFound] = useState<{ request: TrackRequest; order: OrderDetail } | null>(null);
  const [returning, setReturning] = useState<ReturnOptions | null>(null);
  const [sent, setSent] = useState<ReturnView | null>(null);
  const returnOptions = useGuestReturnOptions();
  const guestReturn = useGuestReturn();
  const reset = () => { setFound(null); setReturning(null); setSent(null); returnOptions.reset(); guestReturn.reset(); };
  const startReturn = async (request: TrackRequest) => {
    try {
      setReturning(await returnOptions.mutateAsync(request));
    } catch (error) {
      toast.error(errorMessage(t, error));
    }
  };
  const schema = z.object({
    orderNumber: z.string().trim().regex(/^BS-[0-9A-Z]{8}$/i, t('track.numberInvalid')),
    email: z.string().trim().email(t('checkout.emailInvalid')),
  });
  type Values = z.infer<typeof schema>;
  const { register, handleSubmit, formState } = useForm<Values>({ resolver: zodResolver(schema), defaultValues: { orderNumber: '', email: '' } });
  const e = formState.errors;

  const onSubmit = handleSubmit(async (values) => {
    try {
      const order = await track.mutateAsync(values);
      setFound({ request: values, order });
      setReturning(null);
      setSent(null);
    } catch {
      setFound(null);
    }
  });

  return (
    <div className="mx-auto max-w-5xl px-4 py-10 sm:px-8 lg:py-14">
      {found ? (
        <div className="flex flex-col gap-4">
          <button type="button" onClick={reset} className="self-start text-sm font-semibold underline underline-offset-4">
            {t('track.another')}
          </button>
          {sent ? (
            <ReturnDetailView view={sent} orderLink={false} />
          ) : returning ? (
            <div className="flex flex-col gap-6">
              <button type="button" onClick={() => setReturning(null)} className="self-start text-sm font-semibold underline underline-offset-4">
                {t('returns.backToOrder')}
              </button>
              <div>
                <h1 className="font-wide text-2xl md:text-3xl">{t('returns.requestTitle')}</h1>
                <p className="mt-1 text-sm text-steel">{t('orders.order', { number: returning.orderNumber })}</p>
              </div>
              {returning.eligible ? (
                <ReturnRequestForm options={returning} submitting={guestReturn.isPending} error={guestReturn.error}
                  onSubmit={(request) => guestReturn.mutate({ lookup: found.request, request }, {
                    onSuccess: (view) => { setSent(view); toast.success(t('returns.sent', { number: view.returnNumber })); },
                  })} />
              ) : (
                <p role="status" className="rounded-card border border-line p-4 text-sm">{returning.notEligibleReason}</p>
              )}
              {returning.returns.length > 0 && (
                <section aria-labelledby="guest-returns" className="flex flex-col gap-3">
                  <h2 id="guest-returns" className="text-xl font-bold">{t('returns.onThisOrder')}</h2>
                  <ReturnList items={returning.returns} linked={false} />
                </section>
              )}
            </div>
          ) : (
            <OrderDetailView order={found.order}
              onCancel={async () => setFound({ ...found, order: await cancel.mutateAsync(found.request) })}
              cancelling={cancel.isPending} onInvoice={() => downloadTrackedInvoice(found.request)}
              extraActions={mayReturn(found.order) && (
                <Button variant="secondary" loading={returnOptions.isPending} onClick={() => void startReturn(found.request)}
                  icon={<RotateCcw aria-hidden="true" className="size-4" />}>
                  {t('returns.start')}
                </Button>
              )} />
          )}
        </div>
      ) : (
        <div className="mx-auto flex max-w-md flex-col gap-6">
          <div>
            <h1 className="font-wide text-3xl md:text-4xl">{t('track.title')}</h1>
            <p className="mt-2 text-steel">{t('track.intro')}</p>
          </div>
          <form noValidate onSubmit={onSubmit} className="flex flex-col gap-4">
            {track.isError && <p role="alert" className="text-sm font-semibold text-brick">{errorMessage(t, track.error)}</p>}
            <TextField label={t('track.number')} hint={t('track.numberHint')} required autoComplete="off"
              error={e.orderNumber?.message} {...register('orderNumber')} />
            <TextField label={t('checkout.email')} type="email" autoComplete="email" required error={e.email?.message} {...register('email')} />
            <Button type="submit" size="lg" loading={track.isPending}>{t('track.submit')}</Button>
          </form>
        </div>
      )}
    </div>
  );
}
