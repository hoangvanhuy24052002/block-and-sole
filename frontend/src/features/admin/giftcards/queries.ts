import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { api } from '@/lib/api';
import type { GiftCardAction, GiftCardDetail, GiftCardPage, GiftCardSummary, IssueInput } from './types';

const key = ['admin', 'gift-cards'] as const;

export interface GiftCardFilters {
  q: string;
  status: string;
  page: number;
}

export function useGiftCards(filters: GiftCardFilters) {
  return useQuery({
    queryKey: [...key, 'list', filters],
    queryFn: ({ signal }) => {
      const search = new URLSearchParams({ page: String(filters.page), pageSize: '25' });
      if (filters.q) search.set('q', filters.q);
      if (filters.status) search.set('status', filters.status);
      return api<GiftCardPage>(`/admin/gift-cards?${search.toString()}`, { signal });
    },
    placeholderData: keepPreviousData,
  });
}

export function useGiftCardSummary() {
  return useQuery({
    queryKey: [...key, 'summary'],
    queryFn: ({ signal }) => api<GiftCardSummary>('/admin/gift-cards/summary', { signal }),
  });
}

export function useGiftCard(id: string) {
  return useQuery({
    queryKey: [...key, 'one', id],
    queryFn: ({ signal }) => api<GiftCardDetail>(`/admin/gift-cards/${encodeURIComponent(id)}`, { signal }),
  });
}

function useRefresh() {
  const client = useQueryClient();
  return () => {
    void client.invalidateQueries({ queryKey: key });
    void client.invalidateQueries({ queryKey: ['admin', 'audit'] });
  };
}

export function useIssueGiftCard() {
  const refresh = useRefresh();
  return useMutation({
    mutationFn: (input: IssueInput) => api<GiftCardDetail>('/admin/gift-cards', { method: 'POST', body: input }),
    onSuccess: refresh,
  });
}

/** Disable, enable or reissue. Reissue answers with the new card; the others with this card. */
export function useGiftCardAction(id: number) {
  const refresh = useRefresh();
  return useMutation({
    mutationFn: (action: GiftCardAction) => {
      const { kind, ...body } = action;
      return api<GiftCardDetail>(`/admin/gift-cards/${id}/${kind}`, { method: 'POST', body });
    },
    onSuccess: refresh,
  });
}
