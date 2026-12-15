import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { api } from '@/lib/api';
import type { CartView } from './types';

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
