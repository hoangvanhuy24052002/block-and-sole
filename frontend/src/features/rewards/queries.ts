import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { api } from '@/lib/api';
import type { HistoryPage, ProgramView, RewardsView } from './types';

export const rewardsKey = ['account', 'rewards'] as const;

/** The program as the storefront explains it (public). */
export function useRewardsProgram() {
  return useQuery({
    queryKey: ['rewards', 'program'],
    queryFn: ({ signal }) => api<ProgramView>('/rewards/program', { signal }),
    staleTime: 5 * 60_000,
  });
}

export function useMyRewards() {
  return useQuery({
    queryKey: rewardsKey,
    queryFn: ({ signal }) => api<RewardsView>('/account/rewards?pageSize=10', { signal }),
  });
}

export function useRewardsHistory(page: number) {
  return useQuery({
    queryKey: [...rewardsKey, 'history', page],
    queryFn: ({ signal }) => api<HistoryPage>(`/account/rewards/history?page=${page}&pageSize=10`, { signal }),
    placeholderData: keepPreviousData,
    enabled: page > 1,
  });
}
