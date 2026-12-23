import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { api } from '@/lib/api';
import { query } from '../inventory/queries';
import type { Paged } from '../types';
import type { AdminReturn, Inspection, ItemRefund, ReturnCounts, ReturnFilters, ReturnRow } from './types';

const returnsKey = ['admin', 'returns'] as const;

export function useAdminReturns(filters: ReturnFilters) {
  return useQuery({
    queryKey: [...returnsKey, 'list', filters],
    queryFn: ({ signal }) => api<Paged<ReturnRow>>(`/admin/returns${query({ pageSize: 25, ...filters })}`, { signal }),
    placeholderData: keepPreviousData,
  });
}

export function useReturnCounts() {
  return useQuery({
    queryKey: [...returnsKey, 'counts'],
    queryFn: ({ signal }) => api<ReturnCounts>('/admin/returns/counts', { signal }),
  });
}

export function useAdminReturn(number: string) {
  return useQuery({
    queryKey: [...returnsKey, 'one', number],
    queryFn: ({ signal }) => api<AdminReturn>(`/admin/returns/${encodeURIComponent(number)}`, { signal }),
  });
}

export type ReturnAction =
  | { kind: 'approve' }
  | { kind: 'reject'; reason: string }
  | { kind: 'receive'; locationId?: number; items: Inspection[] }
  | { kind: 'refund'; items: ItemRefund[] };

/** Each step returns the updated return; lists, counts, orders, stock and the audit log refresh. */
export function useReturnAction(number: string) {
  const client = useQueryClient();
  const base = `/admin/returns/${encodeURIComponent(number)}`;
  return useMutation({
    mutationFn: (action: ReturnAction) => {
      switch (action.kind) {
        case 'approve':
          return api<AdminReturn>(`${base}/approve`, { method: 'POST', body: {} });
        case 'reject':
          return api<AdminReturn>(`${base}/reject`, { method: 'POST', body: { reason: action.reason } });
        case 'receive':
          return api<AdminReturn>(`${base}/receive`, { method: 'POST', body: { locationId: action.locationId, items: action.items } });
        case 'refund':
          return api<AdminReturn>(`${base}/refund`, { method: 'POST', body: { items: action.items } });
      }
    },
    onSuccess: (view) => {
      client.setQueryData([...returnsKey, 'one', number], view);
      void client.invalidateQueries({ queryKey: [...returnsKey, 'list'] });
      void client.invalidateQueries({ queryKey: [...returnsKey, 'counts'] });
      for (const key of ['orders', 'inventory', 'audit', 'dashboard', 'customers']) {
        void client.invalidateQueries({ queryKey: ['admin', key] });
      }
    },
  });
}
