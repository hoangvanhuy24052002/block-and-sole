import { useMutation, useQuery } from '@tanstack/react-query';
import { api } from '@/lib/api';
import type { BalanceView, GiftCardOptions, PurchaseRequest, PurchaseStart, PurchaseView } from './types';

const KEY_PREFIX = 'bs-gift-purchase:';

export function useGiftCardOptions() {
  return useQuery({
    queryKey: ['gift-cards', 'options'],
    queryFn: ({ signal }) => api<GiftCardOptions>('/gift-cards/options', { signal }),
    staleTime: 60_000,
  });
}

/**
 * Starts a purchase. The key makes a double-click return the same purchase, and it is also what lets this
 * browser (and only this one) see the purchase afterwards, so it is kept in session storage for that tab.
 */
export function useStartPurchase() {
  return useMutation({
    mutationFn: async ({ key, request }: { key: string; request: PurchaseRequest }) => {
      const started = await api<PurchaseStart>('/gift-cards/purchases', { method: 'POST', body: request, headers: { 'Idempotency-Key': key } });
      rememberKey(started.purchaseNumber, key);
      return started;
    },
  });
}

export function rememberKey(purchaseNumber: string, key: string) {
  try {
    sessionStorage.setItem(KEY_PREFIX + purchaseNumber, key);
  } catch {
    // Storage can be blocked; the confirmation page then explains that the receipt email has the details.
  }
}

export function keyFor(purchaseNumber: string): string | null {
  try {
    return sessionStorage.getItem(KEY_PREFIX + purchaseNumber);
  } catch {
    return null;
  }
}

/** Asks the server to check the payment and returns the purchase. Polls while the payment is pending. */
export function useConfirmPurchase(purchaseNumber: string, key: string | null) {
  return useQuery({
    queryKey: ['gift-cards', 'purchase', purchaseNumber],
    queryFn: ({ signal }) => api<PurchaseView>(`/gift-cards/purchases/${encodeURIComponent(purchaseNumber)}/confirm`,
      { method: 'POST', headers: { 'Idempotency-Key': key ?? '' }, signal }),
    enabled: key !== null,
    refetchInterval: (query) => {
      const data = query.state.data;
      return data && data.status === 'AWAITING_PAYMENT' && data.paymentStatus === 'PENDING' && query.state.dataUpdateCount < 20 ? 3000 : false;
    },
    retry: false,
  });
}

export function useCheckBalance() {
  return useMutation({
    mutationFn: (code: string) => api<BalanceView>('/gift-cards/balance', { method: 'POST', body: { code } }),
  });
}
