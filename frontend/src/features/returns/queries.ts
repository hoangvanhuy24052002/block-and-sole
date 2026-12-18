import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { api } from '@/lib/api';
import { ordersKey } from '@/features/orders/queries';
import type { GuestLookup, NewReturn, ReturnOptions, ReturnPage, ReturnView } from './types';

export const returnsKey = ['account', 'returns'] as const;

export function useReturns(page: number) {
  return useQuery({
    queryKey: [...returnsKey, 'list', page],
    queryFn: ({ signal }) => api<ReturnPage>(`/account/returns?page=${page}&pageSize=10`, { signal }),
    placeholderData: keepPreviousData,
  });
}

export function useReturn(returnNumber: string) {
  return useQuery({
    queryKey: [...returnsKey, 'detail', returnNumber],
    queryFn: ({ signal }) => api<ReturnView>(`/account/returns/${encodeURIComponent(returnNumber)}`, { signal }),
    retry: false,
  });
}

export function useReturnOptions(orderNumber: string) {
  return useQuery({
    queryKey: [...returnsKey, 'options', orderNumber],
    queryFn: ({ signal }) => api<ReturnOptions>(`/account/orders/${encodeURIComponent(orderNumber)}/return-options`, { signal }),
    retry: false,
  });
}

export function useRequestReturn(orderNumber: string) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (body: NewReturn) =>
      api<ReturnView>(`/account/orders/${encodeURIComponent(orderNumber)}/returns`, { method: 'POST', body }),
    onSuccess: (view) => {
      client.setQueryData([...returnsKey, 'detail', view.returnNumber], view);
      void client.invalidateQueries({ queryKey: returnsKey });
      void client.invalidateQueries({ queryKey: [...ordersKey, 'detail', orderNumber] });
    },
  });
}

/** Guests: the order number and email go in the body, never in a URL (same limit as order tracking). */
export function useGuestReturnOptions() {
  return useMutation({
    mutationFn: (lookup: GuestLookup) => api<ReturnOptions>('/orders/track/return-options', { method: 'POST', body: lookup }),
  });
}

export function useGuestReturn() {
  return useMutation({
    mutationFn: ({ lookup, request }: { lookup: GuestLookup; request: NewReturn }) =>
      api<ReturnView>('/orders/track/returns', { method: 'POST', body: { ...lookup, request } }),
  });
}
