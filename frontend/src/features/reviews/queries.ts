import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { API_BASE, ApiError, networkError, api, languageHeader, readCookie, type ProblemDetail } from '@/lib/api';
import type { MyReview, ReportReason, ReviewFilters, ReviewInput, ReviewPage, ReviewPhoto } from './types';

const key = (slug: string) => ['reviews', slug] as const;

export function useReviews(slug: string, filters: ReviewFilters) {
  const params = new URLSearchParams({ sort: filters.sort, page: String(filters.page), pageSize: '10' });
  if (filters.rating) params.set('rating', String(filters.rating));
  if (filters.photos) params.set('photos', 'true');
  return useQuery({
    queryKey: [...key(slug), filters],
    queryFn: ({ signal }) => api<ReviewPage>(`/products/${encodeURIComponent(slug)}/reviews?${params}`, { signal }),
    placeholderData: keepPreviousData,
  });
}

export function useMyReviews() {
  return useQuery({
    queryKey: ['account', 'reviews'],
    queryFn: ({ signal }) => api<MyReview[]>('/account/reviews', { signal }),
  });
}

/** Uploads one photo as multipart form data, with the CSRF token like every other unsafe request. */
async function uploadPhoto(reviewId: number, file: File): Promise<ReviewPhoto> {
  const form = new FormData();
  form.append('file', file);
  const headers: Record<string, string> = { Accept: 'application/json', 'Accept-Language': languageHeader() };
  const token = readCookie('XSRF-TOKEN');
  if (token) headers['X-XSRF-TOKEN'] = token;
  let response: Response;
  try {
    response = await fetch(`${API_BASE}/reviews/${reviewId}/photos`, { method: 'POST', headers, body: form, credentials: 'same-origin' });
  } catch {
    throw networkError();
  }
  if (!response.ok) {
    const isJson = (response.headers.get('Content-Type') ?? '').includes('json');
    const problem = isJson ? ((await response.json()) as Partial<ProblemDetail>) : { detail: response.statusText };
    throw new ApiError({ ...problem, status: response.status });
  }
  return (await response.json()) as ReviewPhoto;
}

/** Writes or edits the review, then uploads new photos and removes the ones taken out. */
export function useSaveReview(slug: string) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: async ({ id, input, add, remove }: { id?: number; input: ReviewInput; add: File[]; remove: number[] }) => {
      const saved = id
        ? await api<MyReview>(`/reviews/${id}`, { method: 'PUT', body: input })
        : await api<MyReview>(`/products/${encodeURIComponent(slug)}/reviews`, { method: 'POST', body: input });
      for (const photoId of remove) await api<undefined>(`/reviews/${saved.id}/photos/${photoId}`, { method: 'DELETE' });
      const failed: string[] = [];
      for (const file of add) {
        try {
          await uploadPhoto(saved.id, file);
        } catch (error) {
          failed.push(`${file.name}: ${error instanceof Error ? error.message : String(error)}`);
        }
      }
      return { saved, failed };
    },
    onSettled: () => {
      void client.invalidateQueries({ queryKey: key(slug) });
      void client.invalidateQueries({ queryKey: ['account', 'reviews'] });
    },
  });
}

export function useDeleteReview(slug: string) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (id: number) => api<undefined>(`/reviews/${id}`, { method: 'DELETE' }),
    // The dialog closes once the lists are up to date, so a deleted review is not shown again for a moment.
    onSuccess: () => Promise.all([
      client.invalidateQueries({ queryKey: key(slug) }),
      client.invalidateQueries({ queryKey: ['account', 'reviews'] }),
    ]),
  });
}

export function useHelpful(slug: string) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: ({ id, helpful }: { id: number; helpful: boolean }) =>
      api<{ helpfulCount: number }>(`/reviews/${id}/helpful`, { method: helpful ? 'POST' : 'DELETE' }),
    onSuccess: () => void client.invalidateQueries({ queryKey: key(slug) }),
  });
}

export function useReportReview() {
  return useMutation({
    mutationFn: ({ id, reason, note }: { id: number; reason: ReportReason; note?: string }) =>
      api<undefined>(`/reviews/${id}/report`, { method: 'POST', body: { reason, note } }),
  });
}
