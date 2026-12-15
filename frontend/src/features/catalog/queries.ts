import { keepPreviousData, useQueries, useQuery } from '@tanstack/react-query';
import { api } from '@/lib/api';
import type {
  BrandEntry,
  HomeContent,
  Navigation,
  ProductDetail,
  ProductPage,
  SizeRow,
  SkuAvailability,
  Suggestions,
} from './types';

export function useNavigation() {
  return useQuery({
    queryKey: ['navigation'],
    queryFn: ({ signal }) => api<Navigation>('/navigation', { signal }),
    staleTime: 5 * 60_000,
  });
}

export function useBrands() {
  return useQuery({
    queryKey: ['brands'],
    queryFn: ({ signal }) => api<{ brands: BrandEntry[] }>('/brands', { signal }),
    staleTime: 5 * 60_000,
  });
}

export function useHome() {
  return useQuery({
    queryKey: ['home'],
    queryFn: ({ signal }) => api<HomeContent>('/content/home', { signal }),
    staleTime: 60_000,
  });
}

/**
 * Pages 1..pages of a list, each cached on its own. "Load more" adds a page to the URL, so going
 * Back restores every loaded page from cache and the scroll position still fits.
 */
export function useProductPages(endpoint: '/products' | '/search', params: URLSearchParams, pages: number) {
  const base = new URLSearchParams(params);
  base.delete('page');
  base.delete('view');
  base.sort();
  return useQueries({
    queries: Array.from({ length: pages }, (_, i) => {
      const p = new URLSearchParams(base);
      p.set('page', String(i + 1));
      const qs = p.toString();
      return {
        queryKey: ['products', endpoint, qs],
        queryFn: ({ signal }: { signal: AbortSignal }) => api<ProductPage>(`${endpoint}?${qs}`, { signal }),
        staleTime: 60_000,
        placeholderData: i === 0 ? keepPreviousData : undefined,
      };
    }),
  });
}

export function useProduct(slug: string) {
  return useQuery({
    queryKey: ['product', slug],
    queryFn: ({ signal }) => api<ProductDetail>(`/products/${encodeURIComponent(slug)}`, { signal }),
    staleTime: 60_000,
  });
}

/** Live stock, never cached for long: "Only 3 left" must be true. */
export function useAvailability(slug: string) {
  return useQuery({
    queryKey: ['availability', slug],
    queryFn: ({ signal }) =>
      api<{ skus: SkuAvailability[] }>(`/products/${encodeURIComponent(slug)}/availability`, { signal }),
    staleTime: 0,
    refetchOnWindowFocus: true,
  });
}

export function useSizeChart(enabled: boolean) {
  return useQuery({
    queryKey: ['size-chart'],
    queryFn: ({ signal }) => api<{ rows: SizeRow[] }>('/size-chart', { signal }),
    staleTime: 60 * 60_000,
    enabled,
  });
}

export function useSuggestions(query: string) {
  return useQuery({
    queryKey: ['suggest', query],
    queryFn: ({ signal }) => api<Suggestions>(`/search/suggest?q=${encodeURIComponent(query)}`, { signal }),
    enabled: query.length >= 2,
    staleTime: 60_000,
    placeholderData: keepPreviousData,
  });
}

export function usePopularSearches() {
  return useQuery({
    queryKey: ['popular-searches'],
    queryFn: ({ signal }) => api<{ searches: string[] }>('/search/popular', { signal }),
    staleTime: 5 * 60_000,
  });
}

export function useCardsBySlug(slugs: string[]) {
  const qs = new URLSearchParams({ slug: slugs.join(','), pageSize: String(Math.max(1, slugs.length)) }).toString();
  return useQuery({
    queryKey: ['products', 'by-slug', qs],
    queryFn: ({ signal }) => api<ProductPage>(`/products?${qs}`, { signal }),
    enabled: slugs.length > 0,
    staleTime: 60_000,
  });
}
