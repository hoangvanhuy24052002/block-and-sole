import { loadStripe, type Stripe, type StripeElementLocale } from '@stripe/stripe-js';
import { lang, pathIn } from '@/lib/locale';

const cache = new Map<string, Promise<Stripe | null>>();

/** Stripe's own fields and messages, in the page's language (I30). */
export function stripeLocale(): StripeElementLocale {
  return lang() === 'fr' ? 'fr-CA' : 'en';
}

/** Where Stripe sends the customer back after a bank page: the same language they left from (I30). */
export function returnUrl(path: string): string {
  return `${window.location.origin}${pathIn(lang(), path)}`;
}

/** Stripe.js is loaded from Stripe only when checkout reaches payment, once per key. */
export function stripeFor(publishableKey: string): Promise<Stripe | null> {
  let promise = cache.get(publishableKey);
  if (!promise) {
    promise = loadStripe(publishableKey);
    // A failed load (bad connection, ad blocker) is not kept, so the next try loads the script again.
    promise.catch(() => cache.delete(publishableKey));
    cache.set(publishableKey, promise);
  }
  return promise;
}
