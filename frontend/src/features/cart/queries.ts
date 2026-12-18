import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { api } from '@/lib/api';
import type { CartView, EstimateView } from './types';

/** Reset by the sign-in and sign-out code: the bag belongs to whoever is signed in. */
export const cartKey = ['cart'] as const;

export function useCart() {
  return useQuery({
    queryKey: cartKey,
    queryFn: ({ signal }) => api<CartView>('/cart', { signal }),
    staleTime: 30_000,
  });
}

function useCartMutation<I>(request: (input: I) => Promise<CartView>) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: request,
    onSuccess: (view) => client.setQueryData(cartKey, view),
  });
}

export function useAddToBag() {
  return useCartMutation((input: { sku: string; quantity: number }) =>
    api<CartView>('/cart/items', { method: 'POST', body: input }));
}

export interface LineChange {
  id: number;
  quantity?: number;
  sku?: string;
  savedForLater?: boolean;
}

export function useUpdateLine() {
  return useCartMutation(({ id, ...change }: LineChange) =>
    api<CartView>(`/cart/items/${id}`, { method: 'PATCH', body: change }));
}

export function useRemoveLine() {
  return useCartMutation((id: number) => api<CartView>(`/cart/items/${id}`, { method: 'DELETE' }));
}

export function useDismissCartNotice() {
  return useCartMutation(() => api<CartView>('/cart/notice/dismiss', { method: 'POST' }));
}

export function useApplyCoupon() {
  return useCartMutation((code: string) => api<CartView>('/cart/coupon', { method: 'PUT', body: { code } }));
}

export function useRemoveCoupon() {
  return useCartMutation(() => api<CartView>('/cart/coupon', { method: 'DELETE' }));
}

/** Delivery and tax for a province. Keyed by the bag's own numbers so it follows every bag change. */
export function useEstimate(province: string | null, cart: CartView | undefined) {
  return useQuery({
    queryKey: ['cart', 'estimate', province, cart?.itemCount, cart?.subtotal, cart?.discount, cart?.coupon?.code, cart?.reward?.points],
    queryFn: ({ signal }) => api<EstimateView>(`/cart/estimate?province=${province}`, { signal }),
    enabled: province !== null && cart !== undefined && cart.items.length > 0,
    staleTime: 30_000,
  });
}

/** Points to spend on the bag, in whole steps; 0 or DELETE for none. */
export function useSetReward() {
  return useCartMutation((points: number) =>
    points === 0
      ? api<CartView>('/cart/reward', { method: 'DELETE' })
      : api<CartView>('/cart/reward', { method: 'PUT', body: { points } }));
}
