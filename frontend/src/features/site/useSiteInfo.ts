import { useQuery } from '@tanstack/react-query';
import { api } from '@/lib/api';

/** Public store details from GET /api/v1/site (backend: settings.SiteInfo). */
export interface SiteInfo {
  storeName: string;
  slogan: string;
  announcement?: string;
  supportEmail: string;
  country: string;
  currency: string;
  deliveryNote: string;
  phone?: string;
  address?: string;
  returnWindowDays: number;
  /** Social pages the store has set up, in a fixed order. */
  social: Array<{ network: 'instagram' | 'tiktok' | 'youtube' | 'facebook' | 'x'; url: string }>;
}

export const siteInfoQuery = {
  queryKey: ['site-info'] as const,
  queryFn: ({ signal }: { signal: AbortSignal }) => api<SiteInfo>('/site', { signal }),
  staleTime: 5 * 60_000,
};

export function useSiteInfo() {
  return useQuery(siteInfoQuery);
}
