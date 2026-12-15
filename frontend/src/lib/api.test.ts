import { describe, expect, it, vi } from 'vitest';
import { api, ApiError } from './api';

function jsonResponse(status: number, body: unknown, contentType = 'application/json') {
  return new Response(JSON.stringify(body), { status, headers: { 'Content-Type': contentType } });
}

describe('api client', () => {
  it('returns the parsed body on success', async () => {
    vi.spyOn(globalThis, 'fetch').mockResolvedValue(jsonResponse(200, { storeName: 'Block & Sole' }));
    await expect(api('/site')).resolves.toEqual({ storeName: 'Block & Sole' });
    expect(fetch).toHaveBeenCalledWith('/api/v1/site', expect.objectContaining({ credentials: 'same-origin', method: 'GET' }));
  });

  it('turns Problem Details into an ApiError with code, request ID and field errors', async () => {
    vi.spyOn(globalThis, 'fetch').mockResolvedValue(
      jsonResponse(
        400,
        {
          status: 400,
          code: 'VALIDATION_FAILED',
          detail: 'Some fields are not valid.',
          requestId: 'req-123',
          errors: [{ field: 'email', code: 'Email', message: 'must be a well-formed email address' }],
        },
        'application/problem+json',
      ),
    );
    const error = await api('/x', { method: 'POST', body: {} }).catch((e: unknown) => e);
    expect(error).toBeInstanceOf(ApiError);
    expect(error).toMatchObject({ status: 400, code: 'VALIDATION_FAILED', requestId: 'req-123', message: 'Some fields are not valid.' });
    expect((error as ApiError).fieldErrors).toHaveLength(1);
  });

  it('sends the CSRF cookie value in X-XSRF-TOKEN on unsafe methods only', async () => {
    document.cookie = 'XSRF-TOKEN=abc%3D123; path=/';
    const fetchMock = vi.spyOn(globalThis, 'fetch').mockImplementation(async () => new Response(null, { status: 204 }));

    await api('/cart', { method: 'POST', body: { sku: 'X' } });
    await api('/site');

    const [, postInit] = fetchMock.mock.calls[0] ?? [];
    const [, getInit] = fetchMock.mock.calls[1] ?? [];
    expect((postInit?.headers as Record<string, string>)['X-XSRF-TOKEN']).toBe('abc=123');
    expect((getInit?.headers as Record<string, string>)['X-XSRF-TOKEN']).toBeUndefined();
  });

  it('reports a network failure as NETWORK_ERROR', async () => {
    vi.spyOn(globalThis, 'fetch').mockRejectedValue(new TypeError('Failed to fetch'));
    await expect(api('/site')).rejects.toMatchObject({ code: 'NETWORK_ERROR', status: 0 });
  });

  it('handles a non-JSON server error', async () => {
    vi.spyOn(globalThis, 'fetch').mockResolvedValue(
      new Response('Bad gateway', { status: 502, statusText: 'Bad Gateway', headers: { 'X-Request-Id': 'r-9' } }),
    );
    await expect(api('/site')).rejects.toMatchObject({ status: 502, code: 'INTERNAL_ERROR', requestId: 'r-9' });
  });
});
