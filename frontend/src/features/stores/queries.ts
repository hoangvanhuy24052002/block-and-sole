import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { api } from '@/lib/api';
import type { StoreDetail, StoreSearch, StoreStock } from './types';

export function useStoreSearch(q: string) {
  return useQuery({
    queryKey: ['stores', 'search', q],
    queryFn: ({ signal }) => api<StoreSearch>(`/stores${q ? `?q=${encodeURIComponent(q)}` : ''}`, { signal }),
    placeholderData: keepPreviousData,
    staleTime: 60_000,
  });
}

export function useStore(slug: string) {
  return useQuery({
    queryKey: ['stores', 'detail', slug],
    queryFn: ({ signal }) => api<StoreDetail>(`/stores/${encodeURIComponent(slug)}`, { signal }),
    retry: false,
    staleTime: 60_000,
  });
}

/** Stock of one live product at this store; runs only once a product is chosen. */
export function useStoreStock(slug: string, productSlug: string | null) {
  return useQuery({
    queryKey: ['stores', 'stock', slug, productSlug],
    queryFn: ({ signal }) =>
      api<StoreStock>(`/stores/${encodeURIComponent(slug)}/stock?product=${encodeURIComponent(productSlug ?? '')}`, { signal }),
    enabled: productSlug !== null,
    retry: false,
  });
}
