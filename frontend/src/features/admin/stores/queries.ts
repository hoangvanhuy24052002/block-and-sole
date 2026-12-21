import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { api } from '@/lib/api';
import { uploadForm } from '../upload';
import type { AdminStore, AdminStoreRow, DayInput, DetailsInput, HolidayInput } from './types';

const storesKey = ['admin', 'stores'] as const;

export function useAdminStores() {
  return useQuery({
    queryKey: [...storesKey, 'list'],
    queryFn: ({ signal }) => api<AdminStoreRow[]>('/admin/stores', { signal }),
  });
}

export function useAdminStore(id: number) {
  return useQuery({
    queryKey: [...storesKey, 'one', id],
    queryFn: ({ signal }) => api<AdminStore>(`/admin/stores/${id}`, { signal }),
    enabled: Number.isFinite(id) && id > 0,
  });
}

export type StoreAction =
  | { kind: 'details'; input: DetailsInput }
  | { kind: 'hours'; days: DayInput[]; version: number }
  | { kind: 'addHoliday'; input: HolidayInput }
  | { kind: 'removeHoliday'; holidayId: number }
  | { kind: 'addImage'; file: File; alt: string }
  | { kind: 'updateImage'; imageId: number; alt: string }
  | { kind: 'removeImage'; imageId: number };

/** Every change returns the whole store; the list, the public store pages and the audit log refresh. */
export function useStoreAction(id: number) {
  const client = useQueryClient();
  const base = `/admin/stores/${id}`;
  return useMutation({
    mutationFn: (action: StoreAction): Promise<AdminStore> => {
      switch (action.kind) {
        case 'details':
          return api<AdminStore>(base, { method: 'PUT', body: action.input });
        case 'hours':
          return api<AdminStore>(`${base}/hours`, { method: 'PUT', body: { days: action.days, version: action.version } });
        case 'addHoliday':
          return api<AdminStore>(`${base}/holidays`, { method: 'POST', body: action.input });
        case 'removeHoliday':
          return api<AdminStore>(`${base}/holidays/${action.holidayId}`, { method: 'DELETE' });
        case 'addImage': {
          const form = new FormData();
          form.append('file', action.file);
          return uploadForm<AdminStore>(`${base}/images?alt=${encodeURIComponent(action.alt)}`, form);
        }
        case 'updateImage':
          return api<AdminStore>(`${base}/images/${action.imageId}`, { method: 'PUT', body: { alt: action.alt } });
        case 'removeImage':
          return api<AdminStore>(`${base}/images/${action.imageId}`, { method: 'DELETE' });
      }
    },
    onSuccess: (store) => {
      client.setQueryData([...storesKey, 'one', id], store);
      void client.invalidateQueries({ queryKey: [...storesKey, 'list'] });
      void client.invalidateQueries({ queryKey: ['stores'] });
      void client.invalidateQueries({ queryKey: ['admin', 'audit'] });
    },
  });
}
