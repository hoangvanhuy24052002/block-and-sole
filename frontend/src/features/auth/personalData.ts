import type { Query, QueryClient } from '@tanstack/react-query';

/** What every visitor sees the same, so it can stay when someone signs in or out. */
const SHARED = new Set<unknown>(['session', 'home', 'navigation', 'site-info', 'brands', 'faq', 'footer', 'page', 'popular-searches', 'size-chart',
  'stores', 'seo-redirect', 'products', 'suggest', 'availability', 'verify-email', 'confirm-email']);

function personal(query: Query) {
  const [area, , detail] = query.queryKey;
  // The product itself is shared; its release view, reviews and recommendations depend on the customer.
  if (area === 'product') return detail !== undefined;
  return !SHARED.has(area);
}

/**
 * Drops everything saved for the person who was signed in: orders, staff pages, order confirmations, the bag (I37).
 * Anything not known to be shared counts as personal. What is on screen outside the account and staff pages loads again.
 */
export function forgetPersonalData(client: QueryClient) {
  const gated = (query: Query) => query.queryKey[0] === 'account' || query.queryKey[0] === 'admin';
  client.removeQueries({ predicate: (query) => personal(query) && (gated(query) || !query.isActive()) });
  void client.resetQueries({ predicate: (query) => personal(query) && query.isActive() });
}
