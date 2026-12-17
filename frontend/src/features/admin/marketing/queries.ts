import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { api } from '@/lib/api';
import { uploadForm } from '../upload';
import type {
  CouponInput, CouponView, FaqInput, FaqView, FooterLinkInput, FooterLinkView, MediaUpload, MediaView, OfferKind,
  OfferPage, PageInput, PageView, PromotionInput, PromotionView, SectionInput, SectionView, SettingChange,
  SettingsView, TargetOption, TargetType,
} from './types';

const ADMIN = ['admin'] as const;
const auditKey = [...ADMIN, 'audit'] as const;
const sectionsKey = [...ADMIN, 'sections'] as const;
const mediaKey = [...ADMIN, 'media'] as const;
const faqKey = [...ADMIN, 'faq'] as const;
const footerKey = [...ADMIN, 'footer-links'] as const;
const pagesKey = [...ADMIN, 'pages'] as const;
const settingsKey = [...ADMIN, 'settings'] as const;

function query(params: Record<string, string | number | undefined>) {
  const search = new URLSearchParams();
  for (const [key, value] of Object.entries(params)) {
    if (value !== undefined && value !== '') search.set(key, String(value));
  }
  const text = search.toString();
  return text ? `?${text}` : '';
}

/** Refreshes the given lists, the audit log, and the storefront data an edit can change. */
function useInvalidate(...keys: ReadonlyArray<readonly string[]>) {
  const client = useQueryClient();
  return () => {
    for (const key of keys) void client.invalidateQueries({ queryKey: key });
    void client.invalidateQueries({ queryKey: auditKey });
  };
}

// --- coupons and promotions ----------------------------------------------------------------------

export function useOffers(kind: OfferKind, q: string, status: string, page: number) {
  return useQuery({
    queryKey: [...ADMIN, kind, { q, status, page }],
    queryFn: ({ signal }) => api<OfferPage>(`/admin/${kind}${query({ q, status, page, pageSize: 25 })}`, { signal }),
    placeholderData: keepPreviousData,
  });
}

export function useCoupon(id: number | undefined) {
  return useQuery({
    queryKey: [...ADMIN, 'coupons', id],
    queryFn: ({ signal }) => api<CouponView>(`/admin/coupons/${id}`, { signal }),
    enabled: id !== undefined,
  });
}

export function usePromotion(id: number | undefined) {
  return useQuery({
    queryKey: [...ADMIN, 'promotions', id],
    queryFn: ({ signal }) => api<PromotionView>(`/admin/promotions/${id}`, { signal }),
    enabled: id !== undefined,
  });
}

export function useSaveCoupon() {
  const invalidate = useInvalidate([...ADMIN, 'coupons']);
  return useMutation({
    mutationFn: ({ id, input }: { id?: number; input: CouponInput }) =>
      id === undefined
        ? api<CouponView>('/admin/coupons', { method: 'POST', body: input })
        : api<CouponView>(`/admin/coupons/${id}`, { method: 'PUT', body: input }),
    onSuccess: invalidate,
  });
}

export function useSavePromotion() {
  const invalidate = useInvalidate([...ADMIN, 'promotions']);
  return useMutation({
    mutationFn: ({ id, input }: { id?: number; input: PromotionInput }) =>
      id === undefined
        ? api<PromotionView>('/admin/promotions', { method: 'POST', body: input })
        : api<PromotionView>(`/admin/promotions/${id}`, { method: 'PUT', body: input }),
    onSuccess: invalidate,
  });
}

export function useDeleteOffer(kind: OfferKind) {
  const invalidate = useInvalidate([...ADMIN, kind]);
  return useMutation({
    mutationFn: ({ id, version }: { id: number; version: number }) =>
      api<undefined>(`/admin/${kind}/${id}`, { method: 'DELETE', body: { version } }),
    onSuccess: invalidate,
  });
}

/** Products, brands or categories matching the search, for the "applies to" picker. */
export function useTargetOptions(type: TargetType, q: string) {
  return useQuery({
    queryKey: [...ADMIN, 'offer-targets', type, q],
    queryFn: ({ signal }) => api<TargetOption[]>(`/admin/offer-targets${query({ type, q })}`, { signal }),
    placeholderData: keepPreviousData,
  });
}

// --- homepage ------------------------------------------------------------------------------------

export function useSections() {
  return useQuery({
    queryKey: sectionsKey,
    queryFn: ({ signal }) => api<SectionView[]>('/admin/content/sections', { signal }),
  });
}

export function useSaveSection() {
  const invalidate = useInvalidate(sectionsKey, ['home']);
  return useMutation({
    mutationFn: ({ id, input }: { id?: number; input: SectionInput }) =>
      id === undefined
        ? api<SectionView>('/admin/content/sections', { method: 'POST', body: input })
        : api<SectionView>(`/admin/content/sections/${id}`, { method: 'PUT', body: input }),
    onSuccess: invalidate,
  });
}

export function useDeleteSection() {
  const invalidate = useInvalidate(sectionsKey, ['home']);
  return useMutation({
    mutationFn: (section: SectionView) =>
      api<undefined>(`/admin/content/sections/${section.id}`, { method: 'DELETE', body: { version: section.version } }),
    onSuccess: invalidate,
  });
}

export function useOrderSections() {
  const client = useQueryClient();
  const invalidate = useInvalidate(sectionsKey, ['home']);
  return useMutation({
    mutationFn: (ids: number[]) => api<SectionView[]>('/admin/content/sections/order', { method: 'PUT', body: { ids } }),
    onSuccess: (sections) => {
      client.setQueryData(sectionsKey, sections);
      invalidate();
    },
  });
}

export function useMediaLibrary(enabled: boolean) {
  return useQuery({
    queryKey: mediaKey,
    queryFn: ({ signal }) => api<MediaView[]>('/admin/content/media', { signal }),
    enabled,
  });
}

export function useUploadMedia() {
  const invalidate = useInvalidate(mediaKey);
  return useMutation({
    mutationFn: ({ upload, onProgress }: { upload: MediaUpload; onProgress?: (fraction: number) => void }) => {
      const form = new FormData();
      form.set('file', upload.file);
      form.set('alt', upload.alt);
      form.set('source', upload.source);
      form.set('licence', upload.licence);
      if (upload.credit) form.set('credit', upload.credit);
      if (upload.creditUrl) form.set('creditUrl', upload.creditUrl);
      return uploadForm<MediaView>('/admin/content/media', form, onProgress);
    },
    onSuccess: invalidate,
  });
}

// --- FAQ and footer links ------------------------------------------------------------------------

export function useAdminFaq() {
  return useQuery({ queryKey: faqKey, queryFn: ({ signal }) => api<FaqView[]>('/admin/content/faq', { signal }) });
}

export function useSaveFaq() {
  const invalidate = useInvalidate(faqKey, ['faq']);
  return useMutation({
    mutationFn: ({ id, input }: { id?: number; input: FaqInput }) =>
      id === undefined
        ? api<FaqView>('/admin/content/faq', { method: 'POST', body: input })
        : api<FaqView>(`/admin/content/faq/${id}`, { method: 'PUT', body: input }),
    onSuccess: invalidate,
  });
}

export function useDeleteFaq() {
  const invalidate = useInvalidate(faqKey, ['faq']);
  return useMutation({
    mutationFn: (entry: FaqView) =>
      api<undefined>(`/admin/content/faq/${entry.id}`, { method: 'DELETE', body: { version: entry.version } }),
    onSuccess: invalidate,
  });
}

/** Reorders the entries of one topic. */
export function useOrderFaq() {
  const invalidate = useInvalidate(faqKey, ['faq']);
  return useMutation({
    mutationFn: (ids: number[]) => api<FaqView[]>('/admin/content/faq/order', { method: 'PUT', body: { ids } }),
    onSuccess: invalidate,
  });
}

export function useAdminFooterLinks() {
  return useQuery({
    queryKey: footerKey,
    queryFn: ({ signal }) => api<FooterLinkView[]>('/admin/content/footer-links', { signal }),
  });
}

export function useSaveFooterLink() {
  const invalidate = useInvalidate(footerKey, ['footer']);
  return useMutation({
    mutationFn: ({ id, input }: { id?: number; input: FooterLinkInput }) =>
      id === undefined
        ? api<FooterLinkView>('/admin/content/footer-links', { method: 'POST', body: input })
        : api<FooterLinkView>(`/admin/content/footer-links/${id}`, { method: 'PUT', body: input }),
    onSuccess: invalidate,
  });
}

export function useDeleteFooterLink() {
  const invalidate = useInvalidate(footerKey, ['footer']);
  return useMutation({
    mutationFn: (link: FooterLinkView) =>
      api<undefined>(`/admin/content/footer-links/${link.id}`, { method: 'DELETE', body: { version: link.version } }),
    onSuccess: invalidate,
  });
}

/** Reorders the links of one column. */
export function useOrderFooterLinks() {
  const invalidate = useInvalidate(footerKey, ['footer']);
  return useMutation({
    mutationFn: (ids: number[]) =>
      api<FooterLinkView[]>('/admin/content/footer-links/order', { method: 'PUT', body: { ids } }),
    onSuccess: invalidate,
  });
}

// --- settings and policy pages -------------------------------------------------------------------

export function useAdminSettings() {
  return useQuery({ queryKey: settingsKey, queryFn: ({ signal }) => api<SettingsView>('/admin/settings', { signal }) });
}

export function useSaveSettings() {
  const client = useQueryClient();
  const invalidate = useInvalidate(settingsKey, ['site-info']);
  return useMutation({
    mutationFn: (changes: SettingChange[]) => api<SettingsView>('/admin/settings', { method: 'PUT', body: { changes } }),
    onSuccess: (view) => {
      client.setQueryData(settingsKey, view);
      invalidate();
    },
  });
}

export function useAdminPages() {
  return useQuery({ queryKey: pagesKey, queryFn: ({ signal }) => api<PageView[]>('/admin/pages', { signal }) });
}

export function useSavePage() {
  const invalidate = useInvalidate(pagesKey, ['page']);
  return useMutation({
    mutationFn: ({ slug, input }: { slug: string; input: PageInput }) =>
      api<PageView>(`/admin/pages/${slug}`, { method: 'PUT', body: input }),
    onSuccess: invalidate,
  });
}
