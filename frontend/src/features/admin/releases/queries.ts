import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { api } from '@/lib/api';
import type { AdminDraw, AdminRelease, AdminReleasePage, ColourwayOption, DrawRun, ReleaseInput, ReleaseView } from './types';

const releasesKey = ['admin', 'releases'] as const;

export function useAdminReleases(view: ReleaseView, q: string, page: number) {
  const params = new URLSearchParams({ view, page: String(page), pageSize: '20' });
  if (q) params.set('q', q);
  return useQuery({
    queryKey: [...releasesKey, { view, q, page }],
    queryFn: ({ signal }) => api<AdminReleasePage>(`/admin/releases?${params.toString()}`, { signal }),
    placeholderData: keepPreviousData,
  });
}

export function useReleaseColourways(q: string, enabled: boolean) {
  return useQuery({
    queryKey: [...releasesKey, 'colourways', q],
    queryFn: ({ signal }) => api<ColourwayOption[]>(`/admin/releases/colourways?q=${encodeURIComponent(q)}`, { signal }),
    enabled,
    placeholderData: keepPreviousData,
  });
}

function useInvalidate() {
  const client = useQueryClient();
  return () => {
    void client.invalidateQueries({ queryKey: releasesKey });
    void client.invalidateQueries({ queryKey: ['releases'] });
  };
}

export function useSaveRelease() {
  const invalidate = useInvalidate();
  return useMutation({
    mutationFn: (args: { id: number; version: number; input: ReleaseInput } | { styleCode: string; input: ReleaseInput }) =>
      'id' in args
        ? api<AdminRelease>(`/admin/releases/${args.id}`, { method: 'PUT', body: { ...args.input, version: args.version } })
        : api<AdminRelease>('/admin/releases', { method: 'POST', body: { ...args.input, styleCode: args.styleCode } }),
    onSuccess: invalidate,
  });
}

export function useChangeReleaseState() {
  const invalidate = useInvalidate();
  return useMutation({
    mutationFn: ({ release, action, note }: { release: AdminRelease; action: 'delay' | 'cancel'; note: string }) =>
      api<AdminRelease>(`/admin/releases/${release.id}/${action}`, {
        method: 'POST', body: { note: note || null, version: release.version },
      }),
    onSuccess: invalidate,
  });
}

export function useDeleteRelease() {
  const invalidate = useInvalidate();
  return useMutation({
    mutationFn: (release: AdminRelease) =>
      api<undefined>(`/admin/releases/${release.id}?version=${release.version}`, { method: 'DELETE' }),
    onSuccess: invalidate,
  });
}

export function useAdminDraw(id: number | null) {
  return useQuery({
    queryKey: [...releasesKey, 'draw', id],
    queryFn: ({ signal }) => api<AdminDraw>(`/admin/releases/${id ?? 0}/draw`, { signal }),
    enabled: id !== null,
  });
}

/** Runs a draw whose entries closed. A second run changes nothing (ran: false). */
export function useRunDraw() {
  const invalidate = useInvalidate();
  return useMutation({
    mutationFn: (id: number) => api<DrawRun>(`/admin/releases/${id}/draw`, { method: 'POST' }),
    onSuccess: invalidate,
  });
}
