import { useMemo, useState } from 'react';
import { Link, Navigate, useNavigate } from 'react-router';
import { useTranslation } from 'react-i18next';
import { useForm, useWatch } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { z } from 'zod';
import { Gift, Lock } from 'lucide-react';
import { Elements, PaymentElement, useElements, useStripe } from '@stripe/react-stripe-js';
import { Button } from '@/components/ui/Button';
import { Checkbox, SelectField, TextField } from '@/components/ui/Field';
import { buttonClasses } from '@/components/ui/buttonStyles';
import { ErrorState, Skeleton } from '@/components/ui/States';
import { cn } from '@/lib/cn';
import { ApiError } from '@/lib/api';
import { usePageTitle } from '@/lib/usePageTitle';
import { errorMessage } from '@/features/auth/formErrors';
import { useSession } from '@/features/auth/queries';
import { PROVINCES } from '@/features/account/types';
import { formatPrice } from '@/features/catalog/format';
import { useCart } from '@/features/cart/queries';
import { useCheckoutOptions, useQuote, useStartCheckout } from '@/features/checkout/queries';
import { stripeFor } from '@/features/checkout/stripe';
import { formatPoints } from '@/features/rewards/format';
import type { CartView } from '@/features/cart/types';
import type { CheckoutRequest, Delivery, OptionsView, QuoteRequest, StartView } from '@/features/checkout/types';

const POSTAL = /^[ABCEGHJ-NPRSTVXY]\d[ABCEGHJ-NPRSTV-Z][ -]?\d[ABCEGHJ-NPRSTV-Z]\d$/i;
const PHONE = /^$|^\+?[0-9 ()-]{7,20}$/;

function percent(rate: number): string {
  return `${Number((rate * 100).toFixed(3))}%`;
}

function newKey(): string {
  return crypto.randomUUID();
}

/**
 * Checkout (spec section 9): contact, delivery, review and payment on one page. The server prices
 * everything; Stripe's Payment Element takes the card, so card data never reaches our server.
 */
export function CheckoutPage() {
  const { t } = useTranslation();
  usePageTitle(t('checkout.title'));
  const cart = useCart();
  const options = useCheckoutOptions();

  if (cart.isPending || options.isPending) {
    return (
      <div aria-busy="true" className="mx-auto grid max-w-[90rem] gap-8 px-4 py-10 sm:px-8 lg:grid-cols-[1fr_24rem]">
        <Skeleton className="h-96" />
        <Skeleton className="h-64" />
      </div>
    );
  }
  if (cart.isError || options.isError) {
    return (
      <div className="mx-auto max-w-[90rem] px-4 py-10 sm:px-8">
        <ErrorState title={t('errors.loadFailed')} body={errorMessage(t, cart.error ?? options.error)}
          onRetry={() => { void cart.refetch(); void options.refetch(); }} />
      </div>
    );
  }
  if (cart.data.items.length === 0) {
    return <Navigate to="/bag" replace />;
  }
  return <CheckoutForm bag={cart.data} opts={options.data} />;
}

function CheckoutForm({ bag, opts }: { bag: CartView; opts: OptionsView }) {
  const { t } = useTranslation();
  const session = useSession();
  const start = useStartCheckout();
  /** One key per set of details: a repeated click returns the same order, changed details never the old one (D143). */
  const [attempt, setAttempt] = useState(() => ({ key: newKey(), details: '' }));
  const [started, setStarted] = useState<StartView | null>(null);
  const [formError, setFormError] = useState<string | null>(null);
  const [giftCode, setGiftCode] = useState<string | null>(null);
  const navigate = useNavigate();
  const user = session.data?.user;

  const required = z.string().trim().min(1, t('auth.required'));
  const schema = z.object({
    email: z.string().trim().email(t('checkout.emailInvalid')),
    firstName: required.max(60),
    lastName: required.max(60),
    phone: z.string().trim().max(30).regex(PHONE, t('account.profile.phoneInvalid')),
    delivery: z.enum(['STANDARD', 'EXPRESS', 'PICKUP']),
    storeId: z.string(),
    line1: z.string().trim().max(120),
    line2: z.string().trim().max(120),
    city: z.string().trim().max(80),
    province: z.string(),
    postalCode: z.string().trim(),
    marketingOptIn: z.boolean(),
  }).superRefine((v, ctx) => {
    if (v.delivery === 'PICKUP') {
      if (!v.storeId) ctx.addIssue({ code: 'custom', path: ['storeId'], message: t('checkout.storeRequired') });
      return;
    }
    if (!v.line1) ctx.addIssue({ code: 'custom', path: ['line1'], message: t('auth.required') });
    if (!v.city) ctx.addIssue({ code: 'custom', path: ['city'], message: t('auth.required') });
    if (!(PROVINCES as readonly string[]).includes(v.province)) ctx.addIssue({ code: 'custom', path: ['province'], message: t('auth.required') });
    if (!POSTAL.test(v.postalCode)) ctx.addIssue({ code: 'custom', path: ['postalCode'], message: t('account.addresses.postalCodeInvalid') });
  });
  type Values = z.infer<typeof schema>;
  const { register, handleSubmit, formState, setError, control } = useForm<Values>({
    resolver: zodResolver(schema),
    defaultValues: {
      email: user?.email ?? '', firstName: user?.firstName ?? '', lastName: user?.lastName ?? '', phone: '',
      delivery: 'STANDARD', storeId: '', line1: '', line2: '', city: '', province: '', postalCode: '',
      marketingOptIn: false, // never pre-ticked (D101)
    },
  });
  const e = formState.errors;
  const values = useWatch({ control });
  const locked = started !== null;

  const quoteRequest = useMemo<QuoteRequest | null>(() => {
    const delivery = (values.delivery ?? 'STANDARD') as Delivery;
    const gift = giftCode ? { giftCardCode: giftCode } : {};
    if (delivery === 'PICKUP') return values.storeId ? { delivery, storeId: Number(values.storeId), ...gift } : null;
    if (!(PROVINCES as readonly string[]).includes(values.province ?? '') || !POSTAL.test(values.postalCode ?? '')) return null;
    return { delivery, address: { line1: 'x', city: 'x', province: values.province, postalCode: values.postalCode }, ...gift };
  }, [values.delivery, values.storeId, values.province, values.postalCode, giftCode]);
  const quote = useQuote(quoteRequest, [bag.subtotal, bag.itemCount, bag.coupon?.code]);
  // A rejected code comes back as a field error on giftCardCode (not found, disabled, empty) or as a rate limit.
  const giftError = giftCode && quote.error instanceof ApiError
    ? quote.error.fieldErrors.find((f) => f.field === 'giftCardCode')?.message
      ?? (quote.error.status === 429 ? quote.error.message : undefined)
    : undefined;
  const coveredByGiftCard = quote.data !== undefined && quote.data.giftCard !== undefined && quote.data.amountDue === 0;

  const onSubmit = handleSubmit(async (v) => {
    setFormError(null);
    const request: CheckoutRequest = {
      email: v.email, firstName: v.firstName, lastName: v.lastName, phone: v.phone || undefined,
      delivery: v.delivery,
      ...(v.delivery === 'PICKUP'
        ? { storeId: Number(v.storeId) }
        : { address: { line1: v.line1, line2: v.line2, city: v.city, province: v.province, postalCode: v.postalCode } }),
      ...(giftCode ? { giftCardCode: giftCode } : {}),
      ...(v.marketingOptIn ? { marketingOptIn: true } : {}),
    };
    const details = JSON.stringify([request, bag.items.map((item) => [item.id, item.quantity]), bag.estimatedTotal,
      bag.coupon?.code, bag.reward]);
    const key = attempt.details && attempt.details !== details ? newKey() : attempt.key;
    setAttempt({ key, details });
    try {
      const view = await start.mutateAsync({ key, request });
      if (!view.clientSecret && view.status === 'CONFIRMED') {
        // The gift card paid everything: there is no card payment, the order is already confirmed.
        navigate(`/checkout/confirmation/${view.orderNumber}`);
        return;
      }
      setStarted(view);
    } catch (error) {
      if (error instanceof ApiError && error.fieldErrors.length > 0) {
        for (const f of error.fieldErrors) {
          const name = f.field.replace(/^address\./, '') as keyof Values;
          setError(name, { message: f.message });
        }
      }
      setFormError(error instanceof ApiError && ['COUPON_REJECTED', 'CHECKOUT_CHANGED', 'PAYMENTS_UNAVAILABLE', 'OUT_OF_STOCK',
        'VALIDATION_FAILED'].includes(error.code) ? error.message : errorMessage(t, error));
    }
  });

  const editDetails = () => {
    // A new attempt gets a new key; the server then replaces the first order if it is still unpaid.
    setAttempt({ key: newKey(), details: '' });
    setStarted(null);
  };

  const delivery = values.delivery ?? 'STANDARD';
  const provinceOptions = [
    { value: '', label: t('account.addresses.choose') },
    ...PROVINCES.map((code) => ({ value: code, label: t(`account.provinces.${code}`) })),
  ];
  const standardLabel = bag.subtotal - bag.discount >= opts.freeThreshold
    ? t('bag.delivery.free') : formatPrice(opts.standardPrice);

  return (
    <div className="mx-auto max-w-[90rem] px-4 py-10 sm:px-8 lg:py-14">
      <h1 className="font-wide text-3xl md:text-4xl">{t('checkout.title')}</h1>
      <p className="mt-2 text-sm text-steel">
        <Link to="/bag" className="underline underline-offset-4 hover:text-ink">{t('checkout.backToBag')}</Link>
      </p>
      {!opts.paymentsAvailable && (
        <p role="alert" className="mt-6 rounded-card border border-brick p-4 text-sm font-semibold text-brick">
          {t('checkout.paymentsUnavailable')}
        </p>
      )}
      <div className="mt-8 grid items-start gap-8 lg:grid-cols-[1fr_24rem] lg:gap-12">
        <div className="flex flex-col gap-10">
          <form noValidate onSubmit={onSubmit} className="flex flex-col gap-10" aria-describedby={formError ? 'checkout-error' : undefined}>
            <fieldset disabled={locked} className="grid gap-4">
              <legend className="mb-4 text-xl font-bold">{t('checkout.contact')}</legend>
              <TextField label={t('checkout.email')} type="email" autoComplete="email" required error={e.email?.message} {...register('email')} />
              <div className="grid gap-4 sm:grid-cols-2">
                <TextField label={t('account.addresses.firstName')} autoComplete="given-name" required error={e.firstName?.message} {...register('firstName')} />
                <TextField label={t('account.addresses.lastName')} autoComplete="family-name" required error={e.lastName?.message} {...register('lastName')} />
              </div>
              <TextField label={t('checkout.phone')} type="tel" autoComplete="tel" hint={t('checkout.phoneHint')} error={e.phone?.message} {...register('phone')} />
              <div className="grid gap-1">
                <Checkbox label={t('marketing.optInLabel')} aria-describedby="checkout-optin-hint" {...register('marketingOptIn')} />
                <p id="checkout-optin-hint" className="pl-8 text-sm text-steel">{user ? t('marketing.optInHint') : t('marketing.optInGuestHint')}</p>
              </div>
            </fieldset>

            <fieldset disabled={locked} className="grid gap-4">
              <legend className="mb-4 text-xl font-bold">{t('checkout.delivery')}</legend>
              <div className="grid gap-2" role="radiogroup" aria-label={t('checkout.deliveryMethod')}>
                {([
                  ['STANDARD', t('checkout.standard'), t('checkout.standardHint'), standardLabel],
                  ['EXPRESS', t('checkout.express'), t('checkout.expressHint'), formatPrice(opts.expressPrice)],
                  ...(opts.stores.length > 0 ? [['PICKUP', t('checkout.pickup'), t('checkout.pickupHint'), t('bag.delivery.free')]] : []),
                ] as Array<[Delivery, string, string, string]>).map(([value, label, hint, price]) => (
                  <label key={value} className={cn('flex cursor-pointer items-start gap-3 rounded-card border p-4',
                    delivery === value ? 'border-ink ring-1 ring-ink' : 'border-line hover:border-ink')}>
                    <input type="radio" value={value} className="mt-1 size-4 accent-ink" {...register('delivery')} />
                    <span className="flex-1">
                      <span className="block font-semibold">{label}</span>
                      <span className="block text-sm text-steel">{hint}</span>
                    </span>
                    <span className="font-semibold">{price}</span>
                  </label>
                ))}
              </div>
              {delivery === 'PICKUP' ? (
                <SelectField label={t('checkout.store')} required error={e.storeId?.message}
                  options={[{ value: '', label: t('checkout.chooseStore') },
                    ...opts.stores.map((s) => ({ value: String(s.id), label: `${s.name}, ${s.city} (${s.province})` }))]}
                  {...register('storeId')} />
              ) : (
                <>
                  <TextField label={t('account.addresses.line1')} autoComplete="address-line1" required error={e.line1?.message} {...register('line1')} />
                  <TextField label={t('account.addresses.line2')} autoComplete="address-line2" error={e.line2?.message} {...register('line2')} />
                  <div className="grid gap-4 sm:grid-cols-3">
                    <TextField label={t('account.addresses.city')} autoComplete="address-level2" required error={e.city?.message} {...register('city')} />
                    <SelectField label={t('account.addresses.province')} autoComplete="address-level1" required options={provinceOptions}
                      error={e.province?.message} {...register('province')} />
                    <TextField label={t('account.addresses.postalCode')} autoComplete="postal-code" required error={e.postalCode?.message} {...register('postalCode')} />
                  </div>
                </>
              )}
            </fieldset>

            <GiftCardField applied={giftCode} locked={locked} error={giftError}
              appliedInfo={quote.data?.giftCard} waitingForAddress={quoteRequest === null}
              onApply={setGiftCode} onRemove={() => setGiftCode(null)} />

            {formError && <p id="checkout-error" role="alert" className="text-sm font-semibold text-brick">{formError}</p>}
            {locked ? (
              <Button type="button" variant="secondary" onClick={editDetails}>{t('checkout.editDetails')}</Button>
            ) : (
              <Button type="submit" size="lg" loading={start.isPending} disabled={(!opts.paymentsAvailable && !coveredByGiftCard) || !bag.readyForCheckout || giftError !== undefined}>
                {coveredByGiftCard ? t('checkout.placeOrder') :
                t('checkout.continueToPayment')}
              </Button>
            )}
          </form>

          {started?.clientSecret && (
            <section aria-labelledby="payment-heading" className="flex flex-col gap-4">
              <h2 id="payment-heading" className="text-xl font-bold">{t('checkout.payment')}</h2>
              <p className="flex items-center gap-2 text-sm text-steel">
                <Lock aria-hidden="true" className="size-4" />{t('checkout.secure')}
              </p>
              <Elements stripe={stripeFor(started.publishableKey)} options={{ clientSecret: started.clientSecret }}>
                <PaymentForm started={started} />
              </Elements>
            </section>
          )}
        </div>

        <aside aria-labelledby="checkout-summary" className="flex flex-col gap-4 rounded-card bg-offwhite p-6 lg:sticky lg:top-32">
          <h2 id="checkout-summary" className="text-xl">{t('bag.summary')}</h2>
          <ul className="flex flex-col gap-3 text-sm" aria-label={t('bag.itemsLabel')}>
            {bag.items.map((l) => (
              <li key={l.id} className="flex justify-between gap-3">
                <span>{l.quantity} × {l.brand} {l.name} <span className="text-steel">· {t('bag.size', { size: l.size })}</span></span>
                <span className="font-semibold">{l.lineTotal !== undefined ? formatPrice(l.lineTotal) : '—'}</span>
              </li>
            ))}
          </ul>
          <dl className="flex flex-col gap-2 border-t border-line pt-3 text-sm">
            <SummaryRow label={t('checkout.subtotal')} value={formatPrice(bag.subtotal)} />
            {bag.promotion && (
              <SummaryRow label={t('bag.promotion', { name: bag.promotion.name })} sale
                value={bag.promotion.discount > 0 ? `−${formatPrice(bag.promotion.discount)}` : t('bag.delivery.free')} />
            )}
            {bag.couponDiscount > 0 && bag.coupon && !bag.coupon.problem && (
              <SummaryRow label={t('bag.coupon.discount', { code: bag.coupon.code })} value={`−${formatPrice(bag.couponDiscount)}`} sale />
            )}
            {bag.reward && bag.reward.points > 0 && (
              <SummaryRow label={t('rewards.line', { points: formatPoints(bag.reward.points) })} value={`−${formatPrice(bag.reward.discount)}`} sale />
            )}
            {quote.data ? (
              <>
                <SummaryRow label={t('checkout.deliveryLine')}
                  value={quote.data.shipping === 0 ? (quote.data.shippingPerk ? t('rewards.freeDelivery') : t('bag.delivery.free')) : formatPrice(quote.data.shipping)} />
                {quote.data.taxes.map((tax) => (
                  <SummaryRow key={tax.type} label={t('bag.tax.line', { type: tax.type, rate: percent(tax.rate) })} value={formatPrice(tax.amount)} />
                ))}
                <div className="flex justify-between border-t border-line pt-3 text-base">
                  <dt className="font-semibold">{t('checkout.total')}</dt>
                  <dd className="font-bold">{formatPrice(quote.data.total)}</dd>
                </div>
                {quote.data.giftCard && (
                  <>
                    <SummaryRow label={t('checkout.giftCard.line', { last4: quote.data.giftCard.last4 })}
                      value={`−${formatPrice(quote.data.giftCard.applied)}`} />
                    <div className="flex justify-between text-base">
                      <dt className="font-semibold">{t('checkout.toPay')}</dt>
                      <dd className="font-bold">{formatPrice(quote.data.amountDue)}</dd>
                    </div>
                  </>
                )}
              </>
            ) : (
              <p className="text-steel">{quote.isError ? errorMessage(t, quote.error) : t('checkout.totalAfterAddress')}</p>
            )}
          </dl>
        </aside>
      </div>
    </div>
  );
}

/** Gift card code: applied to the quote (after tax); the server checks it on every quote and again at checkout. */
function GiftCardField({ applied, appliedInfo, locked, error, waitingForAddress, onApply, onRemove }: {
  applied: string | null;
  appliedInfo?: { last4: string; balance: number; applied: number };
  locked: boolean;
  error?: string;
  waitingForAddress: boolean;
  onApply: (code: string) => void;
  onRemove: () => void;
}) {
  const { t } = useTranslation();
  const [draft, setDraft] = useState('');
  const [draftError, setDraftError] = useState<string | null>(null);
  const apply = () => {
    const code = draft.trim().toUpperCase();
    if (!/^[A-Z0-9 -]{16,40}$/.test(code) || code.replace(/[^A-Z0-9]/g, '').length !== 16) {
      setDraftError(t('checkout.giftCard.invalid'));
      return;
    }
    setDraftError(null);
    onApply(code);
  };
  return (
    <fieldset disabled={locked} className="grid gap-3">
      <legend className="mb-4 flex items-center gap-2 text-xl font-bold">
        <Gift aria-hidden="true" className="size-5" />{t('checkout.giftCard.title')}
      </legend>
      {applied ? (
        <div className="flex flex-wrap items-center justify-between gap-3 rounded-card border border-line p-4 text-sm" role="status">
          <span>
            {appliedInfo
              ? t('checkout.giftCard.applied', { last4: appliedInfo.last4, amount: formatPrice(appliedInfo.applied), balance: formatPrice(appliedInfo.balance) })
              : error ?? (waitingForAddress ? t('checkout.giftCard.afterAddress') : t('checkout.giftCard.checking'))}
          </span>
          <Button type="button" variant="ghost" size="sm" onClick={() => { setDraft(''); onRemove(); }}>{t('checkout.giftCard.remove')}</Button>
        </div>
      ) : (
        <div className="flex flex-wrap items-start gap-3">
          <div className="min-w-60 flex-1">
            <TextField label={t('checkout.giftCard.code')} autoComplete="off" spellCheck={false} value={draft}
              hint={t('checkout.giftCard.hint')} error={draftError ?? undefined}
              onChange={(e) => setDraft(e.target.value)}
              onKeyDown={(e) => { if (e.key === 'Enter') { e.preventDefault(); apply(); } }} />
          </div>
          <Button type="button" variant="secondary" className="mt-7" onClick={apply}>{t('checkout.giftCard.apply')}</Button>
        </div>
      )}
      {applied && error && <p role="alert" className="text-sm font-semibold text-brick">{error}</p>}
      <p className="text-sm text-steel">
        <Link to="/gift-cards/balance" className="underline underline-offset-4 hover:text-ink">{t('checkout.giftCard.checkBalance')}</Link>
      </p>
    </fieldset>
  );
}

function SummaryRow({ label, value, sale }: { label: string; value: string; sale?: boolean }) {
  return (
    <div className={cn('flex justify-between', sale && 'text-brick')}>
      <dt>{label}</dt>
      <dd className="font-semibold">{value}</dd>
    </div>
  );
}

/** Stripe's card fields and the pay button. Success is decided by the server, never by this page. */
function PaymentForm({ started }: { started: StartView }) {
  const { t } = useTranslation();
  const stripe = useStripe();
  const elements = useElements();
  const navigate = useNavigate();
  const [paying, setPaying] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const confirmation = `/checkout/confirmation/${started.orderNumber}`;

  const pay = async () => {
    if (!stripe || !elements) return;
    setPaying(true);
    setError(null);
    const result = await stripe.confirmPayment({
      elements,
      confirmParams: { return_url: `${window.location.origin}${confirmation}` },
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
        {t('checkout.pay', { amount: formatPrice(started.amountDue) })}
      </Button>
      <p className="text-xs text-steel">{t('checkout.holdNote')}</p>
      <Link to="/bag" className={cn(buttonClasses('ghost'), 'self-start')}>{t('checkout.backToBag')}</Link>
    </div>
  );
}
