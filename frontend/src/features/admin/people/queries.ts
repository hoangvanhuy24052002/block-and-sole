import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { api } from '@/lib/api';
import { query } from '../inventory/queries';
import type { AuditEntry, Paged } from '../types';
import type { CustomerRow, CustomerView, InviteInput, RoleView, StaffRow } from './types';

const customersKey = ['admin', 'customers'] as const;
const staffKey = ['admin', 'staff'] as const;

export function useCustomers(filters: { q: string; status: string; page: number }) {
  return useQuery({
    queryKey: [...customersKey, 'list', filters],
    queryFn: ({ signal }) => api<Paged<CustomerRow>>(`/admin/customers${query({ ...filters, pageSize: 25 })}`, { signal }),
    placeholderData: keepPreviousData,
  });
}

export function useCustomer(id: string) {
  return useQuery({
    queryKey: [...customersKey, 'one', id],
    queryFn: ({ signal }) => api<CustomerView>(`/admin/customers/${encodeURIComponent(id)}`, { signal }),
  });
}

export type CustomerAction = { kind: 'suspend'; reason: string } | { kind: 'reinstate' } | { kind: 'note'; body: string };

export function useCustomerAction(id: number) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (action: CustomerAction) => {
      const base = `/admin/customers/${id}`;
      switch (action.kind) {
        case 'suspend':
          return api<CustomerView>(`${base}/suspend`, { method: 'POST', body: { reason: action.reason } });
        case 'note':
          return api<CustomerView>(`${base}/notes`, { method: 'POST', body: { body: action.body } });
        default:
          return api<CustomerView>(`${base}/reinstate`, { method: 'POST', body: {} });
      }
    },
    onSuccess: (view) => {
      client.setQueryData([...customersKey, 'one', String(id)], view);
      void client.invalidateQueries({ queryKey: [...customersKey, 'list'] });
      void client.invalidateQueries({ queryKey: ['admin', 'audit'] });
    },
  });
}

export function useStaff(filters: { q: string; status: string; page: number }) {
  return useQuery({
    queryKey: [...staffKey, 'list', filters],
    queryFn: ({ signal }) => api<Paged<StaffRow>>(`/admin/staff${query({ ...filters, pageSize: 25 })}`, { signal }),
    placeholderData: keepPreviousData,
  });
}

export function useStaffMember(id: string) {
  return useQuery({
    queryKey: [...staffKey, 'one', id],
    queryFn: ({ signal }) => api<StaffRow>(`/admin/staff/${encodeURIComponent(id)}`, { signal }),
  });
}

export function useStaffRoles() {
  return useQuery({
    queryKey: [...staffKey, 'roles'],
    queryFn: ({ signal }) => api<RoleView[]>('/admin/staff/roles', { signal }),
    staleTime: 5 * 60_000,
  });
}

export function useStaffActivity(id: number, page: number) {
  return useQuery({
    queryKey: [...staffKey, 'activity', id, page],
    queryFn: ({ signal }) => api<Paged<AuditEntry>>(`/admin/staff/${id}/activity${query({ page })}`, { signal }),
    placeholderData: keepPreviousData,
  });
}

export type StaffAction =
  | { kind: 'invite'; input: InviteInput }
  | { kind: 'resend'; id: number }
  | { kind: 'update'; id: number; roles: string[]; storeId?: number; version: number }
  | { kind: 'disable'; id: number; reason: string }
  | { kind: 'resetTwoStep'; id: number; reason: string }
  | { kind: 'enable'; id: number };

export function useStaffAction() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (action: StaffAction) => {
      switch (action.kind) {
        case 'invite':
          return api<StaffRow>('/admin/staff/invitations', { method: 'POST', body: action.input });
        case 'resend':
          return api<StaffRow>(`/admin/staff/${action.id}/invitation`, { method: 'POST', body: {} });
        case 'update':
          return api<StaffRow>(`/admin/staff/${action.id}`, { method: 'PUT',
            body: { roles: action.roles, storeId: action.storeId, version: action.version } });
        case 'disable':
          return api<StaffRow>(`/admin/staff/${action.id}/disable`, { method: 'POST', body: { reason: action.reason } });
        case 'resetTwoStep':
          return api<StaffRow>(`/admin/staff/${action.id}/two-step/reset`, { method: 'POST', body: { reason: action.reason } });
        default:
          return api<StaffRow>(`/admin/staff/${action.id}/enable`, { method: 'POST', body: {} });
      }
    },
    onSuccess: (row) => {
      client.setQueryData([...staffKey, 'one', String(row.id)], row);
      void client.invalidateQueries({ queryKey: [...staffKey, 'list'] });
      void client.invalidateQueries({ queryKey: [...staffKey, 'activity'] });
      void client.invalidateQueries({ queryKey: ['admin', 'audit'] });
    },
  });
}
