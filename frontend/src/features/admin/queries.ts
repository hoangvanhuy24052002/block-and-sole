import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { api } from '@/lib/api';
import type {
  AdminBrand,
  AdminCategory,
  AuditEntry,
  BrandInput,
  CategoryInput,
  ModerationFilter,
  ModerationReview,
  Paged,
} from './types';

const ADMIN = ['admin'] as const;
const brandsKey = [...ADMIN, 'brands'] as const;
const categoriesKey = [...ADMIN, 'categories'] as const;
const reviewsKey = [...ADMIN, 'reviews'] as const;
const auditKey = [...ADMIN, 'audit'] as const;

function query(params: Record<string, string | number | undefined>) {
  const search = new URLSearchParams();
  for (const [key, value] of Object.entries(params)) {
    if (value !== undefined && value !== '') search.set(key, String(value));
  }
  const text = search.toString();
  return text ? `?${text}` : '';
}

/** Every admin change can show up in the audit log. */
function useInvalidate(...keys: ReadonlyArray<readonly string[]>) {
  const client = useQueryClient();
  return () => {
    for (const key of keys) void client.invalidateQueries({ queryKey: key });
    void client.invalidateQueries({ queryKey: auditKey });
  };
}

// --- brands -------------------------------------------------------------------------------------

export function useAdminBrands(q: string, page: number) {
  return useQuery({
    queryKey: [...brandsKey, { q, page }],
    queryFn: ({ signal }) => api<Paged<AdminBrand>>(`/admin/brands${query({ q, page, pageSize: 25 })}`, { signal }),
    placeholderData: keepPreviousData,
  });
}

export function useSaveBrand() {
  const invalidate = useInvalidate(brandsKey);
  return useMutation({
    mutationFn: ({ id, input }: { id?: number; input: BrandInput }) =>
      id === undefined
        ? api<AdminBrand>('/admin/brands', { method: 'POST', body: input })
        : api<AdminBrand>(`/admin/brands/${id}`, { method: 'PUT', body: input }),
    onSuccess: invalidate,
  });
}

export function useDeleteBrand() {
  const invalidate = useInvalidate(brandsKey);
  return useMutation({
    mutationFn: (brand: AdminBrand) =>
      api<undefined>(`/admin/brands/${brand.id}`, { method: 'DELETE', body: { version: brand.version } }),
    onSuccess: invalidate,
  });
}

// --- categories ---------------------------------------------------------------------------------

export function useAdminCategories() {
  return useQuery({
    queryKey: categoriesKey,
    queryFn: ({ signal }) => api<AdminCategory[]>('/admin/categories', { signal }),
  });
}

export function useSaveCategory() {
  const invalidate = useInvalidate(categoriesKey);
  return useMutation({
    mutationFn: ({ id, input }: { id?: number; input: CategoryInput }) =>
      id === undefined
        ? api<AdminCategory>('/admin/categories', { method: 'POST', body: input })
        : api<AdminCategory>(`/admin/categories/${id}`, { method: 'PUT', body: input }),
    onSuccess: invalidate,
  });
}

export function useMoveCategory() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: ({ id, direction }: { id: number; direction: 'UP' | 'DOWN' }) =>
      api<AdminCategory[]>(`/admin/categories/${id}/move`, { method: 'POST', body: { direction } }),
    onSuccess: (tree) => {
      client.setQueryData(categoriesKey, tree);
      void client.invalidateQueries({ queryKey: auditKey });
    },
  });
}

export function useDeleteCategory() {
  const invalidate = useInvalidate(categoriesKey);
  return useMutation({
    mutationFn: (category: AdminCategory) =>
      api<undefined>(`/admin/categories/${category.id}`, { method: 'DELETE', body: { version: category.version } }),
    onSuccess: invalidate,
  });
}

// --- review moderation --------------------------------------------------------------------------

export function useModerationQueue(filter: ModerationFilter, page: number) {
  return useQuery({
    queryKey: [...reviewsKey, { filter, page }],
    queryFn: ({ signal }) =>
      api<Paged<ModerationReview>>(`/admin/reviews${query({ filter, page, pageSize: 20 })}`, { signal }),
    placeholderData: keepPreviousData,
  });
}

export type ModerationAction =
  | { kind: 'hide'; id: number; reason: string }
  | { kind: 'restore'; id: number }
  | { kind: 'dismiss'; id: number };

export function useModerate() {
  const invalidate = useInvalidate(reviewsKey);
  return useMutation({
    mutationFn: (action: ModerationAction) => {
      switch (action.kind) {
        case 'hide':
          return api<undefined>(`/admin/reviews/${action.id}/hide`, { method: 'POST', body: { reason: action.reason } });
        case 'restore':
          return api<undefined>(`/admin/reviews/${action.id}/restore`, { method: 'POST' });
        case 'dismiss':
          return api<undefined>(`/admin/reviews/${action.id}/dismiss-reports`, { method: 'POST' });
      }
    },
    onSuccess: invalidate,
  });
}

// --- audit log ----------------------------------------------------------------------------------

export interface AuditFilters {
  entityType: string;
  from: string;
  to: string;
  page: number;
}

export function useAuditLog(filters: AuditFilters) {
  return useQuery({
    queryKey: [...auditKey, filters],
    queryFn: ({ signal }) =>
      api<Paged<AuditEntry>>(`/admin/audit${query({ ...filters, pageSize: 25 })}`, { signal }),
    placeholderData: keepPreviousData,
  });
}

export function useAuditEntityTypes() {
  return useQuery({
    queryKey: [...auditKey, 'entity-types'],
    queryFn: ({ signal }) => api<string[]>('/admin/audit/entity-types', { signal }),
  });
}
