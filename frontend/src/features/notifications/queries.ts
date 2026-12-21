import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { api } from '@/lib/api';

export type Topic = 'ORDER' | 'SUPPORT' | 'RELEASE' | 'DRAW';

export interface Notification {
  id: number;
  topic: Topic;
  title: string;
  body: string;
  link?: string;
  read: boolean;
  createdAt: string;
}

export interface NotificationPage {
  items: Notification[];
  unread: number;
  page: number;
  pageSize: number;
  total: number;
}

/** `emailOptional`: whether the email switch can be turned off for this topic. */
export interface Preference {
  topic: Topic;
  inApp: boolean;
  email: boolean;
  emailOptional: boolean;
}

export const notificationsKey = ['account', 'notifications'] as const;

/** The bell's count: checked every minute while the tab is open. */
export function useUnreadCount(enabled: boolean) {
  return useQuery({
    queryKey: [...notificationsKey, 'unread'],
    queryFn: ({ signal }) => api<{ unread: number }>('/account/notifications/unread', { signal }),
    enabled,
    refetchInterval: 60_000,
    refetchIntervalInBackground: false,
  });
}

export function useNotifications(page: number, enabled = true) {
  return useQuery({
    queryKey: [...notificationsKey, 'list', page],
    queryFn: ({ signal }) => api<NotificationPage>(`/account/notifications?page=${page}&pageSize=20`, { signal }),
    placeholderData: keepPreviousData,
    enabled,
  });
}

export function useMarkRead() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (id: number) => api<{ unread: number }>(`/account/notifications/${id}/read`, { method: 'POST' }),
    onSuccess: () => void client.invalidateQueries({ queryKey: notificationsKey }),
  });
}

export function useMarkAllRead() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: () => api<{ unread: number }>('/account/notifications/read-all', { method: 'POST' }),
    onSuccess: () => void client.invalidateQueries({ queryKey: notificationsKey }),
  });
}

export function usePreferences() {
  return useQuery({
    queryKey: ['account', 'notification-preferences'],
    queryFn: ({ signal }) => api<Preference[]>('/account/notification-preferences', { signal }),
  });
}

export function useSavePreferences() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (topics: Omit<Preference, 'emailOptional'>[]) =>
      api<Preference[]>('/account/notification-preferences', { method: 'PUT', body: { topics } }),
    onSuccess: (prefs) => client.setQueryData(['account', 'notification-preferences'], prefs),
  });
}
