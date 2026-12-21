import { API_BASE, ApiError, languageHeader, readCookie, type ProblemDetail } from '@/lib/api';

/**
 * Sends a multipart form with upload progress (fetch cannot report upload progress, so this uses XHR).
 * Same rules as {@link api}: same-site cookies, the CSRF token on the request, Problem Details on failure.
 */
export function uploadForm<T>(path: string, form: FormData, onProgress?: (fraction: number) => void,
  signal?: AbortSignal): Promise<T> {
  return new Promise<T>((resolve, reject) => {
    const xhr = new XMLHttpRequest();
    xhr.open('POST', `${API_BASE}${path}`);
    xhr.withCredentials = true;
    xhr.setRequestHeader('Accept', 'application/json');
    xhr.setRequestHeader('Accept-Language', languageHeader());
    const token = readCookie('XSRF-TOKEN');
    if (token) xhr.setRequestHeader('X-XSRF-TOKEN', token);
    xhr.upload.onprogress = (event) => {
      if (event.lengthComputable) onProgress?.(event.loaded / event.total);
    };
    xhr.onload = () => {
      const isJson = (xhr.getResponseHeader('Content-Type') ?? '').includes('json');
      const body: unknown = isJson && xhr.responseText ? JSON.parse(xhr.responseText) : undefined;
      if (xhr.status >= 200 && xhr.status < 300) {
        resolve(body as T);
        return;
      }
      const problem = (body ?? {}) as Partial<ProblemDetail>;
      reject(new ApiError({
        ...problem,
        status: xhr.status,
        detail: problem.detail ?? xhr.statusText,
        requestId: problem.requestId ?? xhr.getResponseHeader('X-Request-Id') ?? undefined,
      }));
    };
    xhr.onerror = () => reject(new ApiError({ status: 0, code: 'NETWORK_ERROR', detail: 'Could not reach the server.' }));
    xhr.onabort = () => reject(new DOMException('Aborted', 'AbortError'));
    signal?.addEventListener('abort', () => xhr.abort(), { once: true });
    xhr.send(form);
  });
}
