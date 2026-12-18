import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { api } from '@/lib/api';
import type { CalendarPage, DrawEntry, ProductReleaseView, Reminder } from './types';

/** Personal (Elite window, limit, reminders): under 'account' so it is dropped when someone else signs in. */
const productReleaseKey = (slug: string) => ['account', 'product-release', slug] as const;
const remindersKey = ['account', 'reminders'] as const;

/** The first {@code pages} pages of 24 in one request, so "Load more" keeps the month groups in one list. */
export function useReleaseCalendar(view: 'upcoming' | 'past', pages: number) {
  return useQuery({
    queryKey: ['releases', view, pages],
    queryFn: ({ signal }) => api<CalendarPage>(`/releases?view=${view}&page=1&pageSize=${24 * pages}`, { signal }),
    placeholderData: keepPreviousData,
  });
}

export function useProductRelease(slug: string) {
  return useQuery({
    queryKey: productReleaseKey(slug),
    queryFn: ({ signal }) => api<ProductReleaseView>(`/products/${encodeURIComponent(slug)}/release`, { signal }),
  });
}

export function useReminders(enabled = true) {
  return useQuery({
    queryKey: remindersKey,
    queryFn: ({ signal }) => api<{ items: Reminder[] }>('/account/reminders', { signal }),
    enabled,
  });
}

type Target = { kind: 'release'; styleCode: string } | { kind: 'restock'; sku: string };

function path(target: Target) {
  return target.kind === 'release'
    ? `/account/reminders/releases/${encodeURIComponent(target.styleCode)}`
    : `/account/reminders/restock/${encodeURIComponent(target.sku)}`;
}

/** Turns a "Notify me" on or off, then refreshes the product's release panel and the reminders list. */
export function useToggleReminder(slug: string) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: ({ target, on }: { target: Target; on: boolean }) =>
      api<undefined>(path(target), { method: on ? 'PUT' : 'DELETE' }),
    onSuccess: () => {
      void client.invalidateQueries({ queryKey: productReleaseKey(slug) });
      void client.invalidateQueries({ queryKey: remindersKey });
    },
  });
}

export function useForgetReminder() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (id: number) => api<undefined>(`/account/reminders/${id}`, { method: 'DELETE' }),
    onSuccess: (_, id) => {
      client.setQueryData<{ items: Reminder[] }>(remindersKey, (list) =>
        list ? { items: list.items.filter((r) => r.id !== id) } : list);
      void client.invalidateQueries({ queryKey: ['account', 'product-release'] });
    },
  });
}

/** Enters a draw with a size, or changes the entry's size (D87). */
export function useEnterDraw(slug: string) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: ({ styleCode, sku }: { styleCode: string; sku: string }) =>
      api<DrawEntry>(`/releases/${encodeURIComponent(styleCode)}/entry`, { method: 'PUT', body: { sku } }),
    onSuccess: () => client.invalidateQueries({ queryKey: productReleaseKey(slug) }),
  });
}

export function useWithdrawDraw(slug: string) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (styleCode: string) =>
      api<undefined>(`/releases/${encodeURIComponent(styleCode)}/entry`, { method: 'DELETE' }),
    onSuccess: () => client.invalidateQueries({ queryKey: productReleaseKey(slug) }),
  });
}
