import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { api } from '@/lib/api';
import type { Paged } from '../types';
import type {
  AdjustInput,
  Alerts,
  LocationInput,
  LocationView,
  MovementRow,
  PurchaseOrderInput,
  PurchaseOrderRow,
  PurchaseOrderView,
  ReceiveInput,
  StockReport,
  StockRow,
  SupplierInput,
  SupplierView,
  TransferInput,
  TransferRow,
  TransferView,
} from './types';

const stockKey = ['admin', 'inventory'] as const;
const locationsKey = ['admin', 'locations'] as const;
const transfersKey = ['admin', 'transfers'] as const;
const suppliersKey = ['admin', 'suppliers'] as const;
const ordersKey = ['admin', 'purchase-orders'] as const;
const auditKey = ['admin', 'audit'] as const;

export function query(params: Record<string, string | number | undefined>) {
  const search = new URLSearchParams();
  for (const [key, value] of Object.entries(params)) {
    if (value !== undefined && value !== '') search.set(key, String(value));
  }
  const text = search.toString();
  return text ? `?${text}` : '';
}

/** Stock changes show up in the stock list, the report, the history and the audit log. */
function useInvalidate(...keys: ReadonlyArray<readonly string[]>) {
  const client = useQueryClient();
  return () => {
    for (const key of [...keys, auditKey]) void client.invalidateQueries({ queryKey: key });
  };
}

// --- stock --------------------------------------------------------------------------------------

export interface StockFilters {
  q: string;
  status: '' | 'LOW' | 'OUT';
  page: number;
}

export function useStock(filters: StockFilters) {
  return useQuery({
    queryKey: [...stockKey, 'list', filters],
    queryFn: ({ signal }) => api<Paged<StockRow>>(`/admin/inventory${query({ ...filters, pageSize: 25 })}`, { signal }),
    placeholderData: keepPreviousData,
  });
}

/** Sizes matching a search, for adding lines to a transfer or purchase order. */
export function useSizeSearch(q: string) {
  return useQuery({
    queryKey: [...stockKey, 'search', q],
    queryFn: ({ signal }) => api<Paged<StockRow>>(`/admin/inventory${query({ q, pageSize: 10 })}`, { signal }),
    enabled: q.trim().length >= 2,
    placeholderData: keepPreviousData,
  });
}

export function useStockReport() {
  return useQuery({
    queryKey: [...stockKey, 'report'],
    queryFn: ({ signal }) => api<StockReport>('/admin/inventory/report', { signal }),
  });
}

export function useStockAlerts(enabled: boolean) {
  return useQuery({
    queryKey: [...stockKey, 'alerts'],
    queryFn: ({ signal }) => api<Alerts>('/admin/inventory/alerts', { signal }),
    enabled,
  });
}

export function useAdjustStock() {
  const invalidate = useInvalidate(stockKey, locationsKey);
  return useMutation({
    mutationFn: (input: AdjustInput) => api<StockRow>('/admin/inventory/adjustments', { method: 'POST', body: input }),
    onSuccess: invalidate,
  });
}

export interface MovementFilters {
  variantId?: number;
  locationId?: number;
  reason?: string;
  page: number;
}

export function useMovements(filters: MovementFilters, enabled = true) {
  return useQuery({
    queryKey: [...stockKey, 'movements', filters],
    queryFn: ({ signal }) => api<Paged<MovementRow>>(`/admin/inventory/movements${query({ ...filters, pageSize: 10 })}`, { signal }),
    placeholderData: keepPreviousData,
    enabled,
  });
}

// --- locations ----------------------------------------------------------------------------------

export function useLocations() {
  return useQuery({
    queryKey: [...locationsKey, 'list'],
    queryFn: ({ signal }) => api<LocationView[]>('/admin/inventory/locations', { signal }),
  });
}

export function useSaveLocation() {
  const invalidate = useInvalidate(locationsKey, stockKey);
  return useMutation({
    mutationFn: ({ id, input }: { id?: number; input: LocationInput }) =>
      id === undefined
        ? api<LocationView>('/admin/inventory/locations', { method: 'POST', body: input })
        : api<LocationView>(`/admin/inventory/locations/${id}`, { method: 'PUT', body: input }),
    onSuccess: invalidate,
  });
}

// --- transfers ----------------------------------------------------------------------------------

export function useTransfers(status: string, page: number) {
  return useQuery({
    queryKey: [...transfersKey, { status, page }],
    queryFn: ({ signal }) => api<Paged<TransferRow>>(`/admin/transfers${query({ status, page, pageSize: 25 })}`, { signal }),
    placeholderData: keepPreviousData,
  });
}

export function useTransfer(id: number | undefined) {
  return useQuery({
    queryKey: [...transfersKey, 'one', id ?? 0],
    queryFn: ({ signal }) => api<TransferView>(`/admin/transfers/${id}`, { signal }),
    enabled: id !== undefined,
  });
}

export type TransferAction =
  | { kind: 'save'; id?: number; input: TransferInput }
  | { kind: 'send' | 'cancel'; id: number; version: number }
  | { kind: 'receive'; id: number; input: ReceiveInput };

export function useTransferAction() {
  const invalidate = useInvalidate(transfersKey, stockKey);
  return useMutation({
    mutationFn: (action: TransferAction) => {
      switch (action.kind) {
        case 'save':
          return action.id === undefined
            ? api<TransferView>('/admin/transfers', { method: 'POST', body: action.input })
            : api<TransferView>(`/admin/transfers/${action.id}`, { method: 'PUT', body: action.input });
        case 'receive':
          return api<TransferView>(`/admin/transfers/${action.id}/receive`, { method: 'POST', body: action.input });
        default:
          return api<TransferView>(`/admin/transfers/${action.id}/${action.kind}`, {
            method: 'POST', body: { version: action.version },
          });
      }
    },
    onSuccess: invalidate,
  });
}

// --- suppliers ----------------------------------------------------------------------------------

export function useSuppliers() {
  return useQuery({
    queryKey: suppliersKey,
    queryFn: ({ signal }) => api<SupplierView[]>('/admin/suppliers', { signal }),
  });
}

export function useSaveSupplier() {
  const invalidate = useInvalidate(suppliersKey);
  return useMutation({
    mutationFn: ({ id, input }: { id?: number; input: SupplierInput }) =>
      id === undefined
        ? api<SupplierView>('/admin/suppliers', { method: 'POST', body: input })
        : api<SupplierView>(`/admin/suppliers/${id}`, { method: 'PUT', body: input }),
    onSuccess: invalidate,
  });
}

export function useDeleteSupplier() {
  const invalidate = useInvalidate(suppliersKey);
  return useMutation({
    mutationFn: (supplier: SupplierView) =>
      api<undefined>(`/admin/suppliers/${supplier.id}`, { method: 'DELETE', body: { version: supplier.version } }),
    onSuccess: invalidate,
  });
}

// --- purchase orders ----------------------------------------------------------------------------

export function usePurchaseOrders(status: string, page: number) {
  return useQuery({
    queryKey: [...ordersKey, { status, page }],
    queryFn: ({ signal }) =>
      api<Paged<PurchaseOrderRow>>(`/admin/purchase-orders${query({ status, page, pageSize: 25 })}`, { signal }),
    placeholderData: keepPreviousData,
  });
}

export function usePurchaseOrder(id: number | undefined) {
  return useQuery({
    queryKey: [...ordersKey, 'one', id ?? 0],
    queryFn: ({ signal }) => api<PurchaseOrderView>(`/admin/purchase-orders/${id}`, { signal }),
    enabled: id !== undefined,
  });
}

export type PoAction =
  | { kind: 'save'; id?: number; input: PurchaseOrderInput }
  | { kind: 'send' | 'cancel'; id: number; version: number }
  | { kind: 'receive'; id: number; input: ReceiveInput };

export function usePurchaseOrderAction() {
  const invalidate = useInvalidate(ordersKey, suppliersKey, stockKey);
  return useMutation({
    mutationFn: (action: PoAction) => {
      switch (action.kind) {
        case 'save':
          return action.id === undefined
            ? api<PurchaseOrderView>('/admin/purchase-orders', { method: 'POST', body: action.input })
            : api<PurchaseOrderView>(`/admin/purchase-orders/${action.id}`, { method: 'PUT', body: action.input });
        case 'receive':
          return api<PurchaseOrderView>(`/admin/purchase-orders/${action.id}/receive`, { method: 'POST', body: action.input });
        default:
          return api<PurchaseOrderView>(`/admin/purchase-orders/${action.id}/${action.kind}`, {
            method: 'POST', body: { version: action.version },
          });
      }
    },
    onSuccess: invalidate,
  });
}
