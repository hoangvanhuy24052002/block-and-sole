import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { api } from '@/lib/api';
import { query } from '../inventory/queries';
import type { Paged } from '../types';
import type { AdminOrder, LineQuantity, OrderFilters, OrderQueue, OrderRow, RefundInput, ShipInput } from './types';

const ordersKey = ['admin', 'orders'] as const;

export function useOrders(filters: Partial<OrderFilters> & { pageSize?: number }, enabled = true) {
  return useQuery({
    queryKey: [...ordersKey, 'list', filters],
    queryFn: ({ signal }) => api<Paged<OrderRow>>(`/admin/orders${query({ pageSize: 25, ...filters })}`, { signal }),
    placeholderData: keepPreviousData,
    enabled,
  });
}

export function useOrderQueue() {
  return useQuery({
    queryKey: [...ordersKey, 'queue'],
    queryFn: ({ signal }) => api<OrderQueue>('/admin/orders/queue', { signal }),
  });
}

export function useAdminOrder(number: string) {
  return useQuery({
    queryKey: [...ordersKey, 'one', number],
    queryFn: ({ signal }) => api<AdminOrder>(`/admin/orders/${encodeURIComponent(number)}`, { signal }),
  });
}

export type OrderAction =
  | { kind: 'start' | 'pack' | 'ready' }
  | { kind: 'collect' }
  | { kind: 'ship'; input: ShipInput }
  | { kind: 'shipment'; shipmentId: number; status: 'OUT_FOR_DELIVERY' | 'DELIVERED' }
  | { kind: 'cancel'; reason: string }
  | { kind: 'cancelItems'; items: LineQuantity[]; reason: string }
  | { kind: 'refund'; input: RefundInput }
  | { kind: 'retryRefund'; refundId: number }
  | { kind: 'note'; body: string };

/** Every step returns the updated order, which replaces the cached one; lists and the audit log refresh. */
export function useOrderAction(number: string) {
  const client = useQueryClient();
  const base = `/admin/orders/${encodeURIComponent(number)}`;
  return useMutation({
    mutationFn: (action: OrderAction) => {
      switch (action.kind) {
        case 'ship':
          return api<AdminOrder>(`${base}/shipments`, { method: 'POST', body: action.input });
        case 'shipment':
          return api<AdminOrder>(`${base}/shipments/${action.shipmentId}/status`, { method: 'POST', body: { status: action.status } });
        case 'collect':
          return api<AdminOrder>(`${base}/collect`, { method: 'POST', body: { identityChecked: true } });
        case 'cancel':
          return api<AdminOrder>(`${base}/cancel`, { method: 'POST', body: { reason: action.reason } });
        case 'cancelItems':
          return api<AdminOrder>(`${base}/cancel-items`, { method: 'POST', body: { items: action.items, reason: action.reason } });
        case 'refund':
          return api<AdminOrder>(`${base}/refunds`, { method: 'POST', body: action.input });
        case 'retryRefund':
          return api<AdminOrder>(`${base}/refunds/${action.refundId}/retry`, { method: 'POST', body: {} });
        case 'note':
          return api<AdminOrder>(`${base}/notes`, { method: 'POST', body: { body: action.body } });
        default:
          return api<AdminOrder>(`${base}/${action.kind}`, { method: 'POST', body: {} });
      }
    },
    onSuccess: (order) => {
      client.setQueryData([...ordersKey, 'one', number], order);
      void client.invalidateQueries({ queryKey: [...ordersKey, 'list'] });
      void client.invalidateQueries({ queryKey: [...ordersKey, 'queue'] });
      void client.invalidateQueries({ queryKey: ['admin', 'audit'] });
      void client.invalidateQueries({ queryKey: ['admin', 'customers'] });
      void client.invalidateQueries({ queryKey: ['admin', 'returns'] });
      void client.invalidateQueries({ queryKey: ['admin', 'inventory'] });
      void client.invalidateQueries({ queryKey: ['admin', 'settings'] });
    },
    // The step may have worked although its answer got lost, or someone else was first: show the order as it is.
    onError: () => client.invalidateQueries({ queryKey: [...ordersKey, 'one', number] }),
  });
}
