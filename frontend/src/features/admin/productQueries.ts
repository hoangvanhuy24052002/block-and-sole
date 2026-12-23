import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { api } from '@/lib/api';
import { uploadForm } from './upload';
import type {
  AdminBrand,
  AdminProduct,
  BulkPriceResult,
  ColourwayInput,
  ImageIssue,
  ImageType,
  ImportResult,
  Paged,
  PriceMode,
  ProductInput,
  ProductRow,
  ProductStatus,
  SizeSystem,
  StockLocation,
  Width,
} from './types';

const productsKey = ['admin', 'products'] as const;
const productKey = (id: number) => ['admin', 'product', id] as const;
const issuesKey = ['admin', 'image-issues'] as const;
const auditKey = ['admin', 'audit'] as const;
const brandsKey = ['admin', 'brands'] as const;

function query(params: Record<string, string | number | undefined>) {
  const search = new URLSearchParams();
  for (const [key, value] of Object.entries(params)) {
    if (value !== undefined && value !== '') search.set(key, String(value));
  }
  const text = search.toString();
  return text ? `?${text}` : '';
}

export interface ProductFilters {
  q: string;
  status: ProductStatus | '';
  brandId?: number;
  page: number;
}

export function useAdminProducts(filters: ProductFilters) {
  return useQuery({
    queryKey: [...productsKey, filters],
    queryFn: ({ signal }) => api<Paged<ProductRow>>(`/admin/products${query({ ...filters, pageSize: 25 })}`, { signal }),
    placeholderData: keepPreviousData,
  });
}

export function useAdminProduct(id: number | undefined) {
  return useQuery({
    queryKey: productKey(id ?? 0),
    queryFn: ({ signal }) => api<AdminProduct>(`/admin/products/${id}`, { signal }),
    enabled: id !== undefined,
  });
}

/**
 * Every product change answers with the whole updated product: put it in the cache and refresh the lists
 * and the audit log that show it.
 */
function useProductResult() {
  const client = useQueryClient();
  return (product: AdminProduct) => {
    client.setQueryData(productKey(product.id), product);
    void client.invalidateQueries({ queryKey: productsKey });
    void client.invalidateQueries({ queryKey: issuesKey });
    void client.invalidateQueries({ queryKey: auditKey });
  };
}

export function useCreateProduct() {
  const done = useProductResult();
  return useMutation({
    mutationFn: (input: ProductInput) => api<AdminProduct>('/admin/products', { method: 'POST', body: input }),
    onSuccess: done,
  });
}

/** Any change that returns the product: steps of the add-a-shoe flow, images, sizes, stock, status. */
export type ProductAction =
  | { kind: 'update'; id: number; input: ProductInput }
  | { kind: 'status'; id: number; status: ProductStatus; version: number }
  | { kind: 'duplicate'; id: number }
  | { kind: 'addColour'; productId: number; input: ColourwayInput }
  | { kind: 'updateColour'; id: number; input: ColourwayInput }
  | { kind: 'deleteColour'; id: number; version: number }
  | { kind: 'sizes'; colourwayId: number; sizeSystem: string; from: string; to: string; width: Width; weightGrams: number | null }
  | { kind: 'updateVariant'; id: number; barcode: string; weightGrams: number | null; active: boolean; version: number }
  | { kind: 'deleteVariant'; id: number; version: number }
  | { kind: 'stock'; colourwayId: number; locationId: number; quantities: Array<{ variantId: number; onHand: number; seenOnHand: number }> }
  | { kind: 'updateImage'; id: number; imageType: ImageType; altText: string; source: string; licence: string; credit: string;
      illustrative: boolean; version: number }
  | { kind: 'primary'; id: number }
  | { kind: 'reorder'; colourwayId: number; imageIds: number[] }
  | { kind: 'deleteImage'; id: number; version: number }
  | { kind: 'transfer'; id: number; colourwayId: number; mode: 'COPY' | 'MOVE' };

function run(action: ProductAction): Promise<AdminProduct> {
  switch (action.kind) {
    case 'update':
      return api(`/admin/products/${action.id}`, { method: 'PUT', body: action.input });
    case 'status':
      return api(`/admin/products/${action.id}/status`, { method: 'POST', body: { status: action.status, version: action.version } });
    case 'duplicate':
      return api(`/admin/products/${action.id}/duplicate`, { method: 'POST' });
    case 'addColour':
      return api(`/admin/products/${action.productId}/colourways`, { method: 'POST', body: action.input });
    case 'updateColour':
      return api(`/admin/colourways/${action.id}`, { method: 'PUT', body: action.input });
    case 'deleteColour':
      return api(`/admin/colourways/${action.id}`, { method: 'DELETE', body: { version: action.version } });
    case 'sizes': {
      const { colourwayId, sizeSystem, from, to, width, weightGrams } = action;
      return api(`/admin/colourways/${colourwayId}/sizes`, { method: 'POST', body: { sizeSystem, from, to, width, weightGrams } });
    }
    case 'updateVariant': {
      const { id, barcode, weightGrams, active, version } = action;
      return api(`/admin/variants/${id}`, { method: 'PUT', body: { barcode, weightGrams, active, version } });
    }
    case 'deleteVariant':
      return api(`/admin/variants/${action.id}`, { method: 'DELETE', body: { version: action.version } });
    case 'stock':
      return api(`/admin/colourways/${action.colourwayId}/stock`, {
        method: 'PUT', body: { locationId: action.locationId, quantities: action.quantities },
      });
    case 'updateImage': {
      const { id, imageType, altText, source, licence, credit, illustrative, version } = action;
      return api(`/admin/images/${id}`, { method: 'PUT', body: { imageType, altText, source, licence, credit, illustrative, version } });
    }
    case 'primary':
      return api(`/admin/images/${action.id}/primary`, { method: 'POST' });
    case 'reorder':
      return api(`/admin/colourways/${action.colourwayId}/images/order`, { method: 'PUT', body: { imageIds: action.imageIds } });
    case 'deleteImage':
      return api(`/admin/images/${action.id}`, { method: 'DELETE', body: { version: action.version } });
    case 'transfer':
      return api(`/admin/images/${action.id}/transfer`, { method: 'POST', body: { colourwayId: action.colourwayId, mode: action.mode } });
  }
}

export function useProductAction() {
  const done = useProductResult();
  return useMutation({ mutationFn: run, onSuccess: done });
}

/** Loads the product again, for when something else changed it while it was open. */
export function useReloadProduct(id: number) {
  const client = useQueryClient();
  return () => client.refetchQueries({ queryKey: productKey(id), exact: true });
}

export function useDeleteProduct() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (product: AdminProduct) =>
      api<undefined>(`/admin/products/${product.id}`, { method: 'DELETE', body: { version: product.version } }),
    onSuccess: (_result, product) => {
      client.removeQueries({ queryKey: productKey(product.id) });
      void client.invalidateQueries({ queryKey: productsKey });
      void client.invalidateQueries({ queryKey: auditKey });
    },
  });
}

/** Uploads one image (or replaces one, keeping its place) with progress. */
export function useImageUpload() {
  const done = useProductResult();
  return useMutation({
    mutationFn: ({ colourwayId, replaceId, file, onProgress }: {
      colourwayId: number; replaceId?: number; file: File; onProgress?: (fraction: number) => void;
    }) => {
      const form = new FormData();
      form.append('file', file);
      const path = replaceId === undefined ? `/admin/colourways/${colourwayId}/images` : `/admin/images/${replaceId}/replace`;
      return uploadForm<AdminProduct>(path, form, onProgress);
    },
    onSuccess: done,
  });
}

export function useSizeSystems() {
  return useQuery({
    queryKey: ['admin', 'size-systems'],
    queryFn: ({ signal }) => api<SizeSystem[]>('/admin/size-systems', { signal }),
    staleTime: Infinity,
  });
}

export function useLocations() {
  return useQuery({
    // Its own key: the stock pages keep a list with other fields under ['admin', 'locations'] (I24).
    queryKey: ['admin', 'locations', 'editor'],
    queryFn: ({ signal }) => api<StockLocation[]>('/admin/locations', { signal }),
    staleTime: 5 * 60_000,
  });
}

export function useImageIssues(page: number) {
  return useQuery({
    queryKey: [...issuesKey, page],
    queryFn: ({ signal }) => api<Paged<ImageIssue>>(`/admin/image-issues${query({ page, pageSize: 25 })}`, { signal }),
    placeholderData: keepPreviousData,
  });
}

export interface BulkPriceRequest {
  productIds: number[];
  mode: PriceMode;
  value: number | null;
  saleStartsAt: string | null;
  saleEndsAt: string | null;
  apply: boolean;
}

export function useBulkPrice() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (request: BulkPriceRequest) =>
      api<BulkPriceResult>('/admin/products/bulk-price', { method: 'POST', body: request }),
    onSuccess: (result) => {
      if (!result.applied) return;
      void client.invalidateQueries({ queryKey: productsKey });
      void client.invalidateQueries({ queryKey: ['admin', 'product'] });
      void client.invalidateQueries({ queryKey: auditKey });
    },
  });
}

export function useProductImport() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: ({ file, apply }: { file: File; apply: boolean }) => {
      const form = new FormData();
      form.append('file', file);
      return uploadForm<ImportResult>(`/admin/products/import${apply ? '?apply=true' : ''}`, form);
    },
    onSuccess: (result) => {
      if (!result.applied) return;
      void client.invalidateQueries({ queryKey: productsKey });
      void client.invalidateQueries({ queryKey: ['admin', 'product'] });
      void client.invalidateQueries({ queryKey: auditKey });
    },
  });
}

export function useBrandLogo() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: ({ brandId, file, permission }: { brandId: number; file?: File; permission?: string }) => {
      if (!file) return api<AdminBrand>(`/admin/brands/${brandId}/logo`, { method: 'DELETE' });
      const form = new FormData();
      form.append('file', file);
      form.append('permission', permission ?? '');
      return uploadForm<AdminBrand>(`/admin/brands/${brandId}/logo`, form);
    },
    onSuccess: () => {
      void client.invalidateQueries({ queryKey: brandsKey });
      void client.invalidateQueries({ queryKey: auditKey });
    },
  });
}

/** Every brand for pickers (the brand list is paged; 100 covers the catalogue). */
export function useBrandOptions() {
  return useQuery({
    queryKey: [...brandsKey, 'options'],
    queryFn: ({ signal }) => api<Paged<AdminBrand>>('/admin/brands?pageSize=100', { signal }),
    staleTime: 60_000,
  });
}
