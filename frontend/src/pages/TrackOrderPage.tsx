import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { z } from 'zod';
import { Button } from '@/components/ui/Button';
import { TextField } from '@/components/ui/Field';
import { usePageTitle } from '@/lib/usePageTitle';
import { errorMessage } from '@/features/auth/formErrors';
import { OrderDetailView } from '@/features/orders/OrderDetailView';
import { downloadTrackedInvoice, useCancelTrackedOrder, useTrackOrder } from '@/features/orders/queries';
import type { OrderDetail, TrackRequest } from '@/features/orders/types';

/** /track-order: anyone with the order number and email (guests included) sees the order. */
export function TrackOrderPage() {
  const { t } = useTranslation();
  usePageTitle(t('track.title'));
  const track = useTrackOrder();
  const cancel = useCancelTrackedOrder();
  const [found, setFound] = useState<{ request: TrackRequest; order: OrderDetail } | null>(null);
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
    } catch {
      setFound(null);
    }
  });

  return (
    <div className="mx-auto max-w-5xl px-4 py-10 sm:px-8 lg:py-14">
      {found ? (
        <div className="flex flex-col gap-4">
          <button type="button" onClick={() => setFound(null)} className="self-start text-sm font-semibold underline underline-offset-4">
            {t('track.another')}
          </button>
          <OrderDetailView order={found.order}
            onCancel={async () => setFound({ ...found, order: await cancel.mutateAsync(found.request) })}
            cancelling={cancel.isPending} onInvoice={() => downloadTrackedInvoice(found.request)} />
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
