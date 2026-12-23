import { useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router';
import { useTranslation } from 'react-i18next';
import { useForm, useWatch } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { z } from 'zod';
import { CheckCircle2, Clock, Gift, Lock, Mail } from 'lucide-react';
import { PaymentElement, useElements, useStripe } from '@stripe/react-stripe-js';
import { Button } from '@/components/ui/Button';
import { TextAreaField, TextField } from '@/components/ui/Field';
import { buttonClasses } from '@/components/ui/buttonStyles';
import { ErrorState, Skeleton } from '@/components/ui/States';
import { cn } from '@/lib/cn';
import { ApiError } from '@/lib/api';
import { usePageTitle } from '@/lib/usePageTitle';
import { errorMessage } from '@/features/auth/formErrors';
import { useSession } from '@/features/auth/queries';
import { formatPrice } from '@/features/catalog/format';
import { returnUrl } from '@/features/checkout/stripe';
import { StripeElements } from '@/features/checkout/StripeElements';
import { keyFor, useCheckBalance, useConfirmPurchase, useGiftCardOptions, useStartPurchase } from '@/features/giftcards/queries';
import type { GiftCardOptions, PurchaseStart } from '@/features/giftcards/types';

const PLAIN = /^[^<>]*$/;

/** The card picture: drawn in CSS so there is no image to load. Shows the chosen amount. */
function CardArt({ amount, className }: { amount?: number; className?: string }) {
  const { t } = useTranslation();
  return (
    <div aria-hidden="true" className={cn('relative aspect-[1.6] w-full overflow-hidden rounded-card bg-ink text-paper shadow-lg', className)}>
      <div className="absolute -right-10 -top-16 size-56 rounded-full bg-curb" />
      <div className="absolute -bottom-20 -left-8 size-48 rounded-full border-[18px] border-paper/15" />
      <div className="relative flex h-full flex-col justify-between p-6">
        <span className="font-wide text-lg tracking-wide">{t('brand.name')}</span>
        <div>
          <span className="block text-xs font-semibold uppercase tracking-[0.2em] text-paper/70">{t('giftCards.cardLabel')}</span>
          <span className="font-wide text-4xl tabular-nums">{amount ? formatPrice(amount) : '—'}</span>
        </div>
      </div>
    </div>
  );
}

/** /gift-cards: choose an amount, write a note, pay. The recipient gets the code by email once payment succeeds. */
export function GiftCardsPage() {
  const { t } = useTranslation();
  usePageTitle(t('giftCards.title'));
  const options = useGiftCardOptions();
  return (
    <div className="mx-auto max-w-[90rem] px-4 py-10 sm:px-8 lg:py-14">
      {options.isPending ? (
        <div aria-busy="true" className="grid gap-8 lg:grid-cols-2"><Skeleton className="h-80" /><Skeleton className="h-96" /></div>
      ) : options.isError ? (
        <ErrorState title={t('errors.loadFailed')} body={errorMessage(t, options.error)} onRetry={() => void options.refetch()} />
      ) : (
        <PurchaseForm opts={options.data} />
      )}
    </div>
  );
}

function PurchaseForm({ opts }: { opts: GiftCardOptions }) {
  const { t } = useTranslation();
  const session = useSession();
  const start = useStartPurchase();
  /** One key per set of details: a repeated click returns the same purchase, a new recipient never the old one (D143). */
  const [attempt, setAttempt] = useState(() => ({ key: crypto.randomUUID() as string, details: '' }));
  const [started, setStarted] = useState<PurchaseStart | null>(null);
  const [formError, setFormError] = useState<string | null>(null);
  const user = session.data?.user;

  const text = (max: number) => z.string().trim().max(max).regex(PLAIN, t('giftCards.plainText'));
  const schema = z.object({
    amount: z.string().trim().refine((v) => {
      const n = Number(v);
      return /^\d+$/.test(v) && n >= opts.min && n <= opts.max;
    }, t('giftCards.amountInvalid', { min: formatPrice(opts.min), max: formatPrice(opts.max) })),
    recipientName: text(60).min(1, t('auth.required')),
    recipientEmail: z.string().trim().email(t('checkout.emailInvalid')),
    senderName: text(60).min(1, t('auth.required')),
    message: text(300),
    buyerEmail: z.string().trim().email(t('checkout.emailInvalid')),
  });
  type Values = z.infer<typeof schema>;
  const { register, handleSubmit, formState, setValue, setError, control } = useForm<Values>({
    resolver: zodResolver(schema),
    defaultValues: {
      amount: String(opts.presets[1] ?? opts.presets[0] ?? opts.min), recipientName: '', recipientEmail: '',
      senderName: user?.firstName ?? '', message: '', buyerEmail: user?.email ?? '',
    },
  });
  const e = formState.errors;
  const amount = useWatch({ control, name: 'amount' });
  const message = useWatch({ control, name: 'message' }) ?? '';
  const amountNumber = /^\d+$/.test(amount ?? '') ? Number(amount) : undefined;
  const locked = started !== null;

  const onSubmit = handleSubmit(async (v) => {
    setFormError(null);
    const request = { amount: Number(v.amount), recipientName: v.recipientName, recipientEmail: v.recipientEmail,
      senderName: v.senderName, message: v.message || undefined, buyerEmail: v.buyerEmail };
    const details = JSON.stringify(request);
    const key = attempt.details && attempt.details !== details ? crypto.randomUUID() : attempt.key;
    setAttempt({ key, details });
    try {
      setStarted(await start.mutateAsync({ key, request }));
    } catch (error) {
      if (error instanceof ApiError) {
        for (const f of error.fieldErrors) setError(f.field as keyof Values, { message: f.message });
      }
      setFormError(errorMessage(t, error));
    }
  });

  return (
    <div className="grid items-start gap-10 lg:grid-cols-[minmax(0,5fr)_minmax(0,6fr)] lg:gap-16">
      <section aria-labelledby="gift-heading" className="flex flex-col gap-6 lg:sticky lg:top-32">
        <div>
          <h1 id="gift-heading" className="font-wide text-3xl md:text-5xl">{t('giftCards.title')}</h1>
          <p className="mt-3 max-w-prose text-steel">{t('giftCards.intro')}</p>
        </div>
        <CardArt amount={amountNumber} className="max-w-md" />
        <ul className="grid gap-3 text-sm">
          <li className="flex items-start gap-3"><Mail className="mt-0.5 size-4 shrink-0" aria-hidden="true" />{t('giftCards.point.email')}</li>
          <li className="flex items-start gap-3"><Clock className="mt-0.5 size-4 shrink-0" aria-hidden="true" />{t('giftCards.point.noExpiry')}</li>
          <li className="flex items-start gap-3"><Gift className="mt-0.5 size-4 shrink-0" aria-hidden="true" />{t('giftCards.point.use')}</li>
        </ul>
        <Link to="/gift-cards/balance" className="self-start text-sm font-semibold underline underline-offset-4">{t('giftCards.checkBalance')}</Link>
      </section>

      <div className="flex flex-col gap-10">
        {!opts.paymentsAvailable && (
          <p role="alert" className="rounded-card border border-brick p-4 text-sm font-semibold text-brick">{t('checkout.paymentsUnavailable')}</p>
        )}
        <form noValidate onSubmit={onSubmit} className="flex flex-col gap-10">
          <fieldset disabled={locked} className="grid gap-4">
            <legend className="mb-4 text-xl font-bold">{t('giftCards.amount')}</legend>
            <div className="flex flex-wrap gap-2" role="group" aria-label={t('giftCards.presets')}>
              {opts.presets.map((preset) => (
                <button key={preset} type="button" aria-pressed={amount === String(preset)}
                  onClick={() => setValue('amount', String(preset), { shouldValidate: true })}
                  className={cn('h-11 min-w-20 rounded-control border px-4 font-semibold tabular-nums transition-colors',
                    amount === String(preset) ? 'border-ink bg-ink text-paper' : 'border-line hover:border-ink')}>
                  {formatPrice(preset)}
                </button>
              ))}
            </div>
            <TextField label={t('giftCards.customAmount')} inputMode="numeric" required
              hint={t('giftCards.amountHint', { min: formatPrice(opts.min), max: formatPrice(opts.max) })}
              error={e.amount?.message} {...register('amount')} />
          </fieldset>

          <fieldset disabled={locked} className="grid gap-4">
            <legend className="mb-4 text-xl font-bold">{t('giftCards.to')}</legend>
            <div className="grid gap-4 sm:grid-cols-2">
              <TextField label={t('giftCards.recipientName')} autoComplete="off" required error={e.recipientName?.message} {...register('recipientName')} />
              <TextField label={t('giftCards.recipientEmail')} type="email" autoComplete="off" required
                hint={t('giftCards.recipientEmailHint')} error={e.recipientEmail?.message} {...register('recipientEmail')} />
            </div>
            <TextField label={t('giftCards.senderName')} autoComplete="given-name" required error={e.senderName?.message} {...register('senderName')} />
            <TextAreaField label={t('giftCards.message')} maxLength={300}
              hint={t('giftCards.messageHint', { count: 300 - message.length })} error={e.message?.message} {...register('message')} />
          </fieldset>

          <fieldset disabled={locked} className="grid gap-4">
            <legend className="mb-4 text-xl font-bold">{t('giftCards.you')}</legend>
            <TextField label={t('giftCards.buyerEmail')} type="email" autoComplete="email" required
              hint={t('giftCards.buyerEmailHint')} error={e.buyerEmail?.message} {...register('buyerEmail')} />
          </fieldset>

          {formError && <p role="alert" className="text-sm font-semibold text-brick">{formError}</p>}
          {locked ? (
            <Button type="button" variant="secondary" onClick={() => { setAttempt({ key: crypto.randomUUID(), details: '' }); setStarted(null); }}>
              {t('checkout.editDetails')}
            </Button>
          ) : (
            <Button type="submit" size="lg" loading={start.isPending} disabled={!opts.paymentsAvailable}>
              {t('checkout.continueToPayment')}
            </Button>
          )}
        </form>

        {started && (
          <section aria-labelledby="gift-payment-heading" className="flex flex-col gap-4">
            <h2 id="gift-payment-heading" className="text-xl font-bold">{t('checkout.payment')}</h2>
            <p className="flex items-center gap-2 text-sm text-steel"><Lock aria-hidden="true" className="size-4" />{t('checkout.secure')}</p>
            <StripeElements publishableKey={started.publishableKey} clientSecret={started.clientSecret}>
              <GiftPaymentForm started={started} />
            </StripeElements>
          </section>
        )}
      </div>
    </div>
  );
}

/** Stripe's card fields. The card is issued by the server once Stripe confirms the payment, never by this page. */
function GiftPaymentForm({ started }: { started: PurchaseStart }) {
  const { t } = useTranslation();
  const stripe = useStripe();
  const elements = useElements();
  const navigate = useNavigate();
  const [paying, setPaying] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const confirmation = `/gift-cards/purchase/${started.purchaseNumber}`;

  const pay = async () => {
    if (!stripe || !elements) return;
    setPaying(true);
    setError(null);
    const result = await stripe.confirmPayment({
      elements,
      confirmParams: { return_url: returnUrl(confirmation) },
      redirect: 'if_required',
    });
    setPaying(false);
    if (result.error) {
      setError(result.error.message ?? t('checkout.paymentFailed'));
      return;
    }
    navigate(confirmation);
  };

  return (
    <div className="flex flex-col gap-4">
      <PaymentElement />
      {error && <p role="alert" className="text-sm font-semibold text-brick">{error}</p>}
      <Button size="lg" onClick={() => void pay()} loading={paying} disabled={!stripe || !elements}>
        {t('checkout.pay', { amount: formatPrice(started.amount) })}
      </Button>
      <p className="text-xs text-steel">{t('giftCards.noTax')}</p>
    </div>
  );
}

/** /gift-cards/purchase/:number: the server's word on the payment. Only the browser that bought it holds the key. */
export function GiftCardPurchasePage() {
  const { t } = useTranslation();
  usePageTitle(t('giftCards.confirmation.title'));
  const { number = '' } = useParams();
  const key = keyFor(number);
  const purchase = useConfirmPurchase(number, key);

  const body = key === null ? (
    <p className="text-steel">{t('giftCards.confirmation.otherBrowser')}</p>
  ) : purchase.isPending ? (
    <div aria-busy="true" className="grid gap-3"><Skeleton className="h-8 w-64" /><Skeleton className="h-24 w-full" /></div>
  ) : purchase.isError ? (
    <ErrorState title={t('errors.loadFailed')} body={errorMessage(t, purchase.error)} onRetry={() => void purchase.refetch()} />
  ) : purchase.data.status === 'PAID' ? (
    <div className="flex flex-col gap-4" role="status">
      <CheckCircle2 className="size-10 text-moss" aria-hidden="true" />
      <h1 className="font-wide text-3xl md:text-4xl">{t('giftCards.confirmation.paid')}</h1>
      <p className="text-steel">{t('giftCards.confirmation.paidBody', {
        amount: formatPrice(purchase.data.amount), name: purchase.data.recipientName, email: purchase.data.recipientEmail })}</p>
      <p className="text-sm">{t('giftCards.confirmation.number', { number: purchase.data.purchaseNumber })}</p>
    </div>
  ) : purchase.data.paymentStatus === 'FAILED' ? (
    <div className="flex flex-col gap-4" role="alert">
      <h1 className="font-wide text-3xl md:text-4xl">{t('giftCards.confirmation.failed')}</h1>
      <p className="text-steel">{t('giftCards.confirmation.failedBody')}</p>
    </div>
  ) : (
    <div className="flex flex-col gap-4" role="status">
      <h1 className="font-wide text-3xl md:text-4xl">{t('giftCards.confirmation.pending')}</h1>
      <p className="text-steel">{t('giftCards.confirmation.pendingBody')}</p>
    </div>
  );

  return (
    <div className="mx-auto flex max-w-2xl flex-col gap-8 px-4 py-14 sm:px-8">
      {key === null && <h1 className="font-wide text-3xl md:text-4xl">{t('giftCards.confirmation.title')}</h1>}
      {body}
      <div className="flex flex-wrap gap-3">
        <Link to="/" className={buttonClasses('primary', 'lg')}>{t('confirmation.keepShopping')}</Link>
        <Link to="/gift-cards" className={buttonClasses('secondary', 'lg')}>{t('giftCards.another')}</Link>
      </div>
    </div>
  );
}

/** /gift-cards/balance: anyone with a code sees what is left on it. Guessing is rate limited by the server. */
export function GiftCardBalancePage() {
  const { t } = useTranslation();
  usePageTitle(t('giftCards.balance.title'));
  const check = useCheckBalance();
  const schema = z.object({
    code: z.string().trim().refine((v) => v.replace(/[\s-]/g, '').length === 16, t('checkout.giftCard.invalid')),
  });
  type Values = z.infer<typeof schema>;
  const { register, handleSubmit, formState, setError } = useForm<Values>({ resolver: zodResolver(schema), defaultValues: { code: '' } });

  const onSubmit = handleSubmit(async ({ code }) => {
    try {
      await check.mutateAsync(code);
    } catch (error) {
      const field = error instanceof ApiError ? error.fieldErrors.find((f) => f.field === 'code') : undefined;
      if (field) setError('code', { message: field.message });
    }
  });
  const fieldError = check.error instanceof ApiError && check.error.fieldErrors.some((f) => f.field === 'code');

  return (
    <div className="mx-auto flex max-w-md flex-col gap-6 px-4 py-14 sm:px-8">
      <div>
        <h1 className="font-wide text-3xl md:text-4xl">{t('giftCards.balance.title')}</h1>
        <p className="mt-2 text-steel">{t('giftCards.balance.intro')}</p>
      </div>
      <form noValidate onSubmit={onSubmit} className="flex flex-col gap-4">
        {check.isError && !fieldError && <p role="alert" className="text-sm font-semibold text-brick">{errorMessage(t, check.error)}</p>}
        <TextField label={t('checkout.giftCard.code')} hint={t('checkout.giftCard.hint')} autoComplete="off" spellCheck={false} required
          error={formState.errors.code?.message} {...register('code')} />
        <Button type="submit" size="lg" loading={check.isPending}>{t('giftCards.balance.submit')}</Button>
      </form>
      {check.data && (
        <section aria-live="polite" className="flex flex-col gap-2 rounded-card bg-offwhite p-6">
          <p className="text-sm text-steel">{t('giftCards.balance.ending', { last4: check.data.last4 })}</p>
          <p className="font-wide text-4xl tabular-nums">{formatPrice(check.data.balance)}</p>
          {check.data.status === 'DISABLED' && <p className="text-sm font-semibold text-brick">{t('giftCards.balance.disabled')}</p>}
        </section>
      )}
      <Link to="/gift-cards" className="self-start text-sm font-semibold underline underline-offset-4">{t('giftCards.buy')}</Link>
    </div>
  );
}
