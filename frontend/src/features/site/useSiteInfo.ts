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
}

export const siteInfoQuery = {
  queryKey: ['site-info'] as const,
  queryFn: ({ signal }: { signal: AbortSignal }) => api<SiteInfo>('/site', { signal }),
  staleTime: 5 * 60_000,
};

export function useSiteInfo() {
  return useQuery(siteInfoQuery);
}
