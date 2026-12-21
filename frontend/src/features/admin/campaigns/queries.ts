import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { api } from '@/lib/api';
import type { Topic } from '@/features/marketing/types';
import type { Audience, CampaignInput, CampaignRow, CampaignStatus, CampaignView, ProductPick, SubscriberDetail, SubscriberRow } from './types';

const key = ['admin', 'campaigns'] as const;

export function useCampaigns(status: string) {
  return useQuery({
    queryKey: [...key, 'list', status],
    queryFn: ({ signal }) =>
      api<{ items: CampaignRow[]; counts: Record<CampaignStatus, number> }>(`/admin/campaigns${status ? `?status=${status}` : ''}`, { signal }),
    placeholderData: keepPreviousData,
  });
}

/** Refreshes every 10 s while the campaign is sending, so the counts move. */
export function useCampaign(id: number) {
  return useQuery({
    queryKey: [...key, 'one', id],
    queryFn: ({ signal }) => api<CampaignView>(`/admin/campaigns/${id}`, { signal }),
    enabled: Number.isFinite(id) && id > 0,
    refetchInterval: (q) => (q.state.data?.status === 'SENDING' ? 10_000 : false),
  });
}

export function useAudienceCount(topic: Topic, audience: Audience) {
  return useQuery({
    queryKey: [...key, 'audience', topic, audience],
    queryFn: ({ signal }) => api<{ people: number }>('/admin/campaigns/audience', { method: 'POST', body: { topic, audience }, signal }),
    placeholderData: keepPreviousData,
    staleTime: 30_000,
  });
}

export function useCampaignProducts(q: string) {
  return useQuery({
    queryKey: [...key, 'products', q],
    queryFn: ({ signal }) => api<ProductPick[]>(`/admin/campaigns/products?q=${encodeURIComponent(q)}`, { signal }),
    placeholderData: keepPreviousData,
  });
}

/** Names for the colours a products block already holds. */
export function usePickedProducts(ids: number[]) {
  return useQuery({
    queryKey: [...key, 'picked', ids],
    queryFn: ({ signal }) => api<ProductPick[]>(`/admin/campaigns/products?ids=${ids.join(',')}`, { signal }),
    enabled: ids.length > 0,
    staleTime: 60_000,
    placeholderData: keepPreviousData,
  });
}

export function usePreview() {
  return useMutation({
    mutationFn: (input: CampaignInput) => api<{ subject: string; html: string; text: string }>('/admin/campaigns/preview', { method: 'POST', body: input }),
  });
}

export type CampaignAction =
  | { kind: 'create'; input: CampaignInput }
  | { kind: 'update'; id: number; input: CampaignInput }
  | { kind: 'delete'; id: number; version: number }
  | { kind: 'test'; id: number }
  | { kind: 'schedule'; id: number; version: number; at: string | null }
  | { kind: 'unschedule' | 'pause' | 'resume' | 'cancel'; id: number; version: number };

export function useCampaignAction() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (a: CampaignAction): Promise<CampaignView | { to: string } | undefined> => {
      switch (a.kind) {
        case 'create': return api<CampaignView>('/admin/campaigns', { method: 'POST', body: a.input });
        case 'update': return api<CampaignView>(`/admin/campaigns/${a.id}`, { method: 'PUT', body: a.input });
        case 'delete': return api<undefined>(`/admin/campaigns/${a.id}?version=${a.version}`, { method: 'DELETE' });
        case 'test': return api<{ to: string }>(`/admin/campaigns/${a.id}/test`, { method: 'POST' });
        case 'schedule': return api<CampaignView>(`/admin/campaigns/${a.id}/schedule`, { method: 'POST', body: { at: a.at, version: a.version } });
        default: return api<CampaignView>(`/admin/campaigns/${a.id}/${a.kind}`, { method: 'POST', body: { version: a.version } });
      }
    },
    onSuccess: (result) => {
      if (result && 'id' in result) client.setQueryData([...key, 'one', result.id], result);
      void client.invalidateQueries({ queryKey: [...key, 'list'] });
      void client.invalidateQueries({ queryKey: ['admin', 'audit'] });
    },
  });
}

export function useSubscribers(q: string, topic: string, page: number) {
  return useQuery({
    queryKey: ['admin', 'subscribers', q, topic, page],
    queryFn: ({ signal }) => {
      const params = new URLSearchParams();
      if (q) params.set('q', q);
      if (topic) params.set('topic', topic);
      if (page > 1) params.set('page', String(page));
      const qs = params.toString();
      return api<{ items: SubscriberRow[]; total: number; topicCounts: Record<Topic, number> }>(`/admin/subscribers${qs ? `?${qs}` : ''}`, { signal });
    },
    placeholderData: keepPreviousData,
  });
}

export function useSubscriber(id: number | null) {
  return useQuery({
    queryKey: ['admin', 'subscribers', 'one', id],
    queryFn: ({ signal }) => api<SubscriberDetail>(`/admin/subscribers/${id}`, { signal }),
    enabled: id !== null,
  });
}

export function useRemoveSubscriber() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (id: number) => api<SubscriberDetail>(`/admin/subscribers/${id}/remove`, { method: 'POST' }),
    onSuccess: (detail) => {
      client.setQueryData(['admin', 'subscribers', 'one', detail.subscriber.id], detail);
      void client.invalidateQueries({ queryKey: ['admin', 'subscribers'] });
    },
  });
}
