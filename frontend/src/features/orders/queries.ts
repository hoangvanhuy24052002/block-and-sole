import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { api, apiDownload } from '@/lib/api';
import type { OrderDetail, OrderPage, TrackRequest } from './types';

export const ordersKey = ['account', 'orders'] as const;

export function useOrders(page: number) {
  return useQuery({
    queryKey: [...ordersKey, 'list', page],
    queryFn: ({ signal }) => api<OrderPage>(`/account/orders?page=${page}&pageSize=10`, { signal }),
    placeholderData: keepPreviousData,
  });
}

export function useOrder(orderNumber: string) {
  return useQuery({
    queryKey: [...ordersKey, 'detail', orderNumber],
    queryFn: ({ signal }) => api<OrderDetail>(`/account/orders/${encodeURIComponent(orderNumber)}`, { signal }),
    retry: false,
  });
}

export function useCancelOrder(orderNumber: string) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: () => api<OrderDetail>(`/account/orders/${encodeURIComponent(orderNumber)}/cancel`, { method: 'POST' }),
    onSuccess: (order) => {
      client.setQueryData([...ordersKey, 'detail', orderNumber], order);
      void client.invalidateQueries({ queryKey: [...ordersKey, 'list'] });
    },
  });
}

export function downloadAccountInvoice(orderNumber: string) {
  return apiDownload(`/account/orders/${encodeURIComponent(orderNumber)}/invoice`, `invoice-${orderNumber}.pdf`);
}

/** Guest tracking: order number and email, sent in the body so the email never lands in a URL. */
export function useTrackOrder() {
  return useMutation({
    mutationFn: (request: TrackRequest) => api<OrderDetail>('/orders/track', { method: 'POST', body: request }),
  });
}

export function useCancelTrackedOrder() {
  return useMutation({
    mutationFn: (request: TrackRequest) => api<OrderDetail>('/orders/track/cancel', { method: 'POST', body: request }),
  });
}

export function downloadTrackedInvoice(request: TrackRequest) {
  return apiDownload('/orders/track/invoice', `invoice-${request.orderNumber.trim().toUpperCase()}.pdf`,
    { method: 'POST', body: request });
}
