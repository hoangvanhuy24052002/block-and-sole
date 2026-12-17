import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { api, apiDownload } from '@/lib/api';
import type { Dashboard, Report, ReportInfo } from './types';

export interface RangeParams {
  from?: string;
  to?: string;
}

function search(params: Record<string, string | undefined>) {
  const out = new URLSearchParams();
  for (const [k, v] of Object.entries(params)) if (v) out.set(k, v);
  const text = out.toString();
  return text ? `?${text}` : '';
}

export function useDashboard(range: RangeParams) {
  return useQuery({
    queryKey: ['admin', 'dashboard', range],
    queryFn: ({ signal }) => api<Dashboard>(`/admin/dashboard${search({ from: range.from, to: range.to })}`, { signal }),
    placeholderData: keepPreviousData,
  });
}

export function useReports() {
  return useQuery({
    queryKey: ['admin', 'analytics'],
    queryFn: ({ signal }) => api<ReportInfo[]>('/admin/analytics', { signal }),
    staleTime: Infinity,
  });
}

export function useReport(key: string, range: RangeParams, groupBy?: string) {
  return useQuery({
    queryKey: ['admin', 'analytics', key, range, groupBy],
    queryFn: ({ signal }) => api<Report>(`/admin/analytics/${encodeURIComponent(key)}${search({ from: range.from, to: range.to, groupBy })}`, { signal }),
    placeholderData: keepPreviousData,
  });
}

/** The same report as a CSV file (spreadsheet-safe: the server guards cells that start like a formula). */
export function downloadReport(key: string, range: { from: string; to: string }, groupBy?: string) {
  return apiDownload(`/admin/analytics/${encodeURIComponent(key)}.csv${search({ from: range.from, to: range.to, groupBy })}`,
    `${key}-${range.from}-to-${range.to}.csv`, { accept: 'text/csv' });
}
