import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { api } from '@/lib/api';
import { multipartBody } from '@/features/support/queries';
import { query } from '../inventory/queries';
import type { Paged } from '../types';
import { uploadForm } from '../upload';
import type { AdminTicket, AdminTicketRow, SupportCounts, SupportFilters, TicketUpdate } from './types';

const supportKey = ['admin', 'support'] as const;

export function useAdminTickets(filters: SupportFilters) {
  return useQuery({
    queryKey: [...supportKey, 'list', filters],
    queryFn: ({ signal }) => api<Paged<AdminTicketRow>>(`/admin/support/tickets${query({ pageSize: 25, ...filters })}`, { signal }),
    placeholderData: keepPreviousData,
  });
}

export function useSupportCounts() {
  return useQuery({
    queryKey: [...supportKey, 'counts'],
    queryFn: ({ signal }) => api<SupportCounts>('/admin/support/counts', { signal }),
  });
}

export function useAdminTicket(number: string) {
  return useQuery({
    queryKey: [...supportKey, 'one', number],
    queryFn: ({ signal }) => api<AdminTicket>(`/admin/support/tickets/${encodeURIComponent(number)}`, { signal }),
    retry: false,
  });
}

function useOnTicket(number: string) {
  const client = useQueryClient();
  return (ticket: AdminTicket) => {
    client.setQueryData([...supportKey, 'one', number], ticket);
    void client.invalidateQueries({ queryKey: [...supportKey, 'list'] });
    void client.invalidateQueries({ queryKey: [...supportKey, 'counts'] });
    void client.invalidateQueries({ queryKey: ['admin', 'audit'] });
  };
}

export function useStaffReply(number: string) {
  const onTicket = useOnTicket(number);
  return useMutation({
    mutationFn: ({ message, internal, files }: { message: string; internal: boolean; files: File[] }) =>
      uploadForm<AdminTicket>(`/admin/support/tickets/${encodeURIComponent(number)}/messages`, multipartBody({ message, internal }, files)),
    onSuccess: onTicket,
  });
}

export function useUpdateTicket(number: string) {
  const onTicket = useOnTicket(number);
  return useMutation({
    mutationFn: (body: TicketUpdate) => api<AdminTicket>(`/admin/support/tickets/${encodeURIComponent(number)}`, { method: 'PUT', body }),
    onSuccess: onTicket,
  });
}
