import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { api } from '@/lib/api';
import { cartKey } from '@/features/cart/queries';
import type { CheckoutRequest, OptionsView, OrderView, QuoteRequest, QuoteView, StartView } from './types';

export function useCheckoutOptions() {
  return useQuery({
    queryKey: ['checkout', 'options'],
    queryFn: ({ signal }) => api<OptionsView>('/checkout/options', { signal }),
    staleTime: 60_000,
  });
}

/** Totals for the chosen delivery; only asked once the destination is complete. */
export function useQuote(request: QuoteRequest | null, bagVersion: unknown) {
  return useQuery({
    queryKey: ['cart', 'checkout-quote', request, bagVersion],
    queryFn: ({ signal }) => api<QuoteView>('/checkout/quote', { method: 'POST', body: request, signal }),
    enabled: request !== null,
    retry: false,
    staleTime: 30_000,
  });
}

/** Places the order and starts payment. The key makes a double-click or a retry return the same order. */
export function useStartCheckout() {
  return useMutation({
    mutationFn: ({ key, request }: { key: string; request: CheckoutRequest }) =>
      api<StartView>('/checkout', { method: 'POST', body: request, headers: { 'Idempotency-Key': key } }),
  });
}

/** Another try after a failed payment: the same order, so nothing is held or charged twice. */
export function usePayAgain(orderNumber: string) {
  return useMutation({
    mutationFn: () => api<StartView>(`/checkout/${encodeURIComponent(orderNumber)}/pay`, { method: 'POST' }),
  });
}

/** Asks the server to check the payment with the provider and returns the order. Polls while it is pending. */
export function useConfirmOrder(orderNumber: string) {
  const client = useQueryClient();
  return useQuery({
    queryKey: ['order', orderNumber],
    queryFn: async ({ signal }) => {
      const order = await api<OrderView>(`/checkout/${encodeURIComponent(orderNumber)}/confirm`, { method: 'POST', signal });
      if (order.paymentStatus === 'PAID') void client.invalidateQueries({ queryKey: cartKey });
      return order;
    },
    refetchInterval: (query) => {
      const data = query.state.data;
      return data && data.paymentStatus === 'PENDING' && data.status === 'AWAITING_PAYMENT' && query.state.dataUpdateCount < 20
        ? 3000 : false;
    },
    retry: false,
  });
}
