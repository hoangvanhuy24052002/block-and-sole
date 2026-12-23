import { useEffect, useMemo, useState, type ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import { Elements } from '@stripe/react-stripe-js';
import { Button } from '@/components/ui/Button';
import { stripeFor, stripeLocale } from './stripe';

/** Stripe's fields around `children`, or a clear message and another try when Stripe's script does not load. */
export function StripeElements({ publishableKey, clientSecret, children }: { publishableKey: string; clientSecret: string; children: ReactNode }) {
  const { t } = useTranslation();
  const [stripe, setStripe] = useState(() => stripeFor(publishableKey));
  const [failed, setFailed] = useState(false);
  // Stripe's own component does not expect a load that fails.
  const loaded = useMemo(() => stripe.catch(() => null), [stripe]);
  useEffect(() => {
    let current = true;
    stripe.catch(() => {
      if (current) setFailed(true);
    });
    return () => { current = false; };
  }, [stripe]);

  if (failed) {
    return (
      <div className="flex flex-col items-start gap-3">
        <p role="alert" className="text-sm font-semibold text-brick">{t('checkout.formNotLoaded')}</p>
        <Button variant="secondary" onClick={() => { setFailed(false); setStripe(stripeFor(publishableKey)); }}>{t('errors.tryAgain')}</Button>
      </div>
    );
  }
  return <Elements stripe={loaded} options={{ clientSecret, locale: stripeLocale() }}>{children}</Elements>;
}
