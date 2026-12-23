import i18next from 'i18next';
import { lang } from './locale';

/**
 * The one HTTP client for the Block & Sole API.
 * - Same-site requests with cookies (session lives in an HttpOnly cookie; nothing in localStorage).
 * - Sends the CSRF token from the XSRF-TOKEN cookie on every unsafe request.
 * - Turns RFC 9457 Problem Details into an ApiError with a stable `code`.
 */

export interface FieldError {
  field: string;
  code: string;
  message: string;
}

export interface ProblemDetail {
  type?: string;
  title?: string;
  status: number;
  detail?: string;
  code?: string;
  requestId?: string;
  errors?: FieldError[];
}

export class ApiError extends Error {
  readonly status: number;
  readonly code: string;
  readonly requestId: string | undefined;
  readonly fieldErrors: FieldError[];

  constructor(problem: ProblemDetail) {
    super(problem.detail ?? problem.title ?? 'Request failed');
    this.name = 'ApiError';
    this.status = problem.status;
    this.code = problem.code ?? (problem.status === 0 ? 'NETWORK_ERROR' : 'UNKNOWN');
    this.requestId = problem.requestId;
    this.fieldErrors = problem.errors ?? [];
  }
}

/** No answer at all: offline, or the server can't be reached. In the page's language, since pages show it as it is (I31). */
export function networkError() {
  return new ApiError({ status: 0, code: 'NETWORK_ERROR', detail: i18next.t('errors.network') });
}

const UNSAFE_METHODS = new Set(['POST', 'PUT', 'PATCH', 'DELETE']);
export const API_BASE = '/api/v1';

/** The Accept-Language value for the page's language; every request sends it (D110). */
export function languageHeader(): string {
  return lang() === 'fr' ? 'fr-CA' : 'en-CA';
}

export function readCookie(name: string): string | undefined {
  const prefix = `${name}=`;
  const found = document.cookie.split('; ').find((part) => part.startsWith(prefix));
  return found ? decodeURIComponent(found.slice(prefix.length)) : undefined;
}

export interface RequestOptions {
  method?: 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE';
  body?: unknown;
  headers?: Record<string, string>;
  signal?: AbortSignal;
}

/**
 * An answer public/early.js already asked for when the page arrived, used once and only for a plain GET within
 * 10 seconds of loading; anything else asks the server again.
 */
function takeEarly(path: string, options: RequestOptions): Promise<Response> | undefined {
  if ((options.method ?? 'GET') !== 'GET' || options.body !== undefined || options.headers) return undefined;
  const early = (window as unknown as { __early?: Map<string, { at: number; response: Promise<Response> }> }).__early;
  const found = early?.get(path);
  if (!found) return undefined;
  early?.delete(path);
  return Date.now() - found.at < 10_000 ? found.response : undefined;
}

export async function api<T>(path: string, options: RequestOptions = {}): Promise<T> {
  const method = options.method ?? 'GET';
  // The server answers in the page's language: content, emails it sends and customer-facing messages (D110).
  const headers: Record<string, string> = { Accept: 'application/json', 'Accept-Language': languageHeader(), ...options.headers };
  if (options.body !== undefined) {
    headers['Content-Type'] = 'application/json';
  }
  if (UNSAFE_METHODS.has(method)) {
    const token = readCookie('XSRF-TOKEN');
    if (token) headers['X-XSRF-TOKEN'] = token;
  }

  let response: Response;
  try {
    const early = typeof window === 'undefined' ? undefined : takeEarly(path, options);
    response = early ? await early.catch(() => fetch(`${API_BASE}${path}`, { headers, credentials: 'same-origin' }))
      : await fetch(`${API_BASE}${path}`, {
      method,
      headers,
      credentials: 'same-origin',
      body: options.body === undefined ? undefined : JSON.stringify(options.body),
      signal: options.signal,
    });
  } catch (cause) {
    if (cause instanceof DOMException && cause.name === 'AbortError') throw cause;
    throw networkError();
  }

  if (response.status === 204) return undefined as T;

  const contentType = response.headers.get('Content-Type') ?? '';
  const isJson = contentType.includes('json');

  if (!response.ok) {
    if (isJson) {
      const problem = (await response.json()) as Partial<ProblemDetail>;
      throw new ApiError({ ...problem, status: response.status });
    }
    throw new ApiError({
      status: response.status,
      code: response.status >= 500 ? 'INTERNAL_ERROR' : 'UNKNOWN',
      detail: i18next.t('errors.loadFailed'),
      requestId: response.headers.get('X-Request-Id') ?? undefined,
    });
  }

  return (isJson ? await response.json() : undefined) as T;
}

/**
 * Downloads a file (such as an invoice PDF) with the same cookies, CSRF token and error handling as {@link api},
 * then hands it to the browser as a download.
 */
export async function apiDownload(path: string, filename: string,
  options: Pick<RequestOptions, 'method' | 'body'> & { accept?: string } = {}) {
  const method = options.method ?? 'GET';
  const headers: Record<string, string> = {
    Accept: `${options.accept ?? 'application/pdf'}, application/problem+json`,
    'Accept-Language': languageHeader(),
  };
  if (options.body !== undefined) headers['Content-Type'] = 'application/json';
  if (UNSAFE_METHODS.has(method)) {
    const token = readCookie('XSRF-TOKEN');
    if (token) headers['X-XSRF-TOKEN'] = token;
  }
  let response: Response;
  try {
    response = await fetch(`${API_BASE}${path}`, {
      method, headers, credentials: 'same-origin',
      body: options.body === undefined ? undefined : JSON.stringify(options.body),
    });
  } catch {
    throw networkError();
  }
  if (!response.ok) {
    const isJson = (response.headers.get('Content-Type') ?? '').includes('json');
    const problem = isJson ? ((await response.json()) as Partial<ProblemDetail>) : { detail: response.statusText };
    throw new ApiError({ ...problem, status: response.status });
  }
  const url = URL.createObjectURL(await response.blob());
  const link = document.createElement('a');
  link.href = url;
  link.download = filename;
  document.body.append(link);
  link.click();
  link.remove();
  setTimeout(() => URL.revokeObjectURL(url), 10_000);
}
