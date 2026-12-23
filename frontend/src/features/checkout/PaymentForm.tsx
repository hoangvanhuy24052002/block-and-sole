import { useState } from 'react';
import { Link } from 'react-router';
import { useTranslation } from 'react-i18next';
import { PaymentElement, useElements, useStripe } from '@stripe/react-stripe-js';
import { Button } from '@/components/ui/Button';
import { buttonClasses } from '@/components/ui/buttonStyles';
import { cn } from '@/lib/cn';
import { formatPrice } from '@/features/catalog/format';
import { returnUrl } from './stripe';
import { StripeElements } from './StripeElements';
import type { StartView } from './types';

interface Props {
  started: StartView;
  /** Stripe accepted the payment; the server still decides whether the order is paid. */
  onPaid: () => void;
}

/** Stripe's card fields and the pay button. Success is decided by the server, never by this form. */
export function PaymentForm({ started, onPaid }: Props) {
  if (!started.clientSecret) return null;
  return (
    <StripeElements publishableKey={started.publishableKey} clientSecret={started.clientSecret}>
      <CardFields started={started} onPaid={onPaid} />
    </StripeElements>
  );
}

function CardFields({ started, onPaid }: Props) {
  const { t } = useTranslation();
  const stripe = useStripe();
  const elements = useElements();
  const [paying, setPaying] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const pay = async () => {
    if (!stripe || !elements) return;
    setPaying(true);
    setError(null);
    const result = await stripe.confirmPayment({
      elements,
      confirmParams: { return_url: returnUrl(`/checkout/confirmation/${started.orderNumber}`) },
      redirect: 'if_required',
    });
    setPaying(false);
    if (result.error) {
      setError(result.error.message ?? t('checkout.paymentFailed'));
      return;
    }
    onPaid();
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
