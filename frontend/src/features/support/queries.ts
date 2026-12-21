import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { API_BASE, ApiError, api, languageHeader, readCookie, type ProblemDetail } from '@/lib/api';
import { uploadForm } from '@/features/admin/upload';
import type { ContactForm, ContactOptions, ContactResult, NewTicket, Ticket, TicketPage } from './types';

export const supportKey = ['account', 'support'] as const;

/** A multipart body: the JSON part "data" and up to three image files "files". */
export function multipartBody(data: unknown, files: File[]): FormData {
  const form = new FormData();
  form.append('data', new Blob([JSON.stringify(data)], { type: 'application/json' }));
  for (const f of files) form.append('files', f);
  return form;
}

export function useContactOptions() {
  return useQuery({
    queryKey: ['support', 'options'],
    queryFn: ({ signal }) => api<ContactOptions>('/support/contact-options', { signal }),
    staleTime: 5 * 60_000,
  });
}

export function useTickets(page: number) {
  return useQuery({
    queryKey: [...supportKey, 'list', page],
    queryFn: ({ signal }) => api<TicketPage>(`/account/support/tickets?page=${page}&pageSize=10`, { signal }),
    placeholderData: keepPreviousData,
  });
}

export function useTicket(number: string) {
  return useQuery({
    queryKey: [...supportKey, 'detail', number],
    queryFn: ({ signal }) => api<Ticket>(`/account/support/tickets/${encodeURIComponent(number)}`, { signal }),
    retry: false,
  });
}

export function useOpenTicket() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: ({ data, files }: { data: NewTicket; files: File[] }) =>
      uploadForm<Ticket>('/account/support/tickets', multipartBody(data, files)),
    onSuccess: (ticket) => {
      client.setQueryData([...supportKey, 'detail', ticket.number], ticket);
      void client.invalidateQueries({ queryKey: [...supportKey, 'list'] });
    },
  });
}

export function useReply(number: string) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: ({ message, files }: { message: string; files: File[] }) =>
      uploadForm<Ticket>(`/account/support/tickets/${encodeURIComponent(number)}/messages`, multipartBody({ message }, files)),
    onSuccess: (ticket) => {
      client.setQueryData([...supportKey, 'detail', number], ticket);
      void client.invalidateQueries({ queryKey: [...supportKey, 'list'] });
    },
  });
}

export function useContact() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: ({ data, files }: { data: ContactForm; files: File[] }) =>
      uploadForm<ContactResult>('/support/contact', multipartBody(data, files)),
    onSuccess: () => void client.invalidateQueries({ queryKey: [...supportKey, 'list'] }),
  });
}

/** A guest's ticket, opened with the token from the emailed link (sent in the body, never in a URL). */
export function useGuestTicket(token: string | null) {
  return useQuery({
    queryKey: ['support', 'guest', token],
    queryFn: ({ signal }) => api<Ticket>('/support/guest/ticket', { method: 'POST', body: { token }, signal }),
    enabled: token !== null,
    retry: false,
  });
}

export function useGuestReply(token: string) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: ({ message, files }: { message: string; files: File[] }) =>
      uploadForm<Ticket>('/support/guest/messages', multipartBody({ token, message }, files)),
    onSuccess: (ticket) => client.setQueryData(['support', 'guest', token], ticket),
  });
}

/**
 * Loads a private attachment as a Blob with the session cookie (and the guest token when given). Attachments
 * never have a public URL (D95), so an <img> cannot point at them directly.
 */
export async function fetchAttachment(path: string, token?: string): Promise<Blob> {
  const headers: Record<string, string> = { Accept: 'image/*, application/problem+json', 'Accept-Language': languageHeader() };
  const init: RequestInit = { credentials: 'same-origin', headers };
  if (token !== undefined) {
    headers['Content-Type'] = 'application/json';
    const csrf = readCookie('XSRF-TOKEN');
    if (csrf) headers['X-XSRF-TOKEN'] = csrf;
    init.method = 'POST';
    init.body = JSON.stringify({ token });
  }
  const response = await fetch(`${API_BASE}${path}`, init);
  if (!response.ok) {
    const isJson = (response.headers.get('Content-Type') ?? '').includes('json');
    const problem = isJson ? ((await response.json()) as Partial<ProblemDetail>) : {};
    throw new ApiError({ ...problem, status: response.status });
  }
  return response.blob();
}
