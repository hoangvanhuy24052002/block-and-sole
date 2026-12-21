import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { api } from '@/lib/api';
import type { MarketingPreferences, Topic, UnsubscribeView } from './types';

const prefsKey = ['account', 'marketing'] as const;

/** The footer form. The answer is the same whatever the address's state (D101). */
export function useSubscribe() {
  return useMutation({
    mutationFn: (email: string) => api<undefined>('/email/subscribe', { method: 'POST', body: { email } }),
  });
}

export function useConfirmSubscription() {
  return useMutation({
    mutationFn: (token: string) => api<{ topics: Topic[] }>('/email/confirm', { method: 'POST', body: { token } }),
  });
}

export function useUnsubscribeLookup(key: string | null) {
  return useQuery({
    queryKey: ['unsubscribe', key],
    queryFn: ({ signal }) => api<UnsubscribeView>('/email/unsubscribe/lookup', { method: 'POST', body: { token: key }, signal }),
    enabled: !!key,
    retry: false,
    staleTime: Infinity,
  });
}

export function useUnsubscribe(key: string | null) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (input: { topic?: Topic; all?: boolean }) =>
      api<UnsubscribeView>('/email/unsubscribe', { method: 'POST', body: { key, topic: input.topic ?? null, all: !!input.all } }),
    onSuccess: (view) => client.setQueryData(['unsubscribe', key], view),
  });
}

export function useMarketingPreferences() {
  return useQuery({
    queryKey: prefsKey,
    queryFn: ({ signal }) => api<MarketingPreferences>('/account/marketing', { signal }),
  });
}

export function useSaveMarketing() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (topics: Topic[]) => api<MarketingPreferences>('/account/marketing', { method: 'PUT', body: { topics } }),
    onSuccess: (prefs) => client.setQueryData(prefsKey, prefs),
  });
}
