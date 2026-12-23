import { QueryClientProvider } from '@tanstack/react-query';
import { act, render, renderHook, screen, waitFor, within } from '@testing-library/react';
import type { ReactNode } from 'react';
import { createMemoryRouter } from 'react-router';
import { RouterProvider } from 'react-router/dom';
import { describe, expect, it } from 'vitest';
import { createQueryClient } from '@/app/queryClient';
import { routes } from '@/app/router';
import { ANONYMOUS, NAVIGATION, SITE, mockApi, problem, signedIn } from '@/test/apiMock';
import { useLogout } from './queries';

describe('signing out (I37)', () => {
  it('forgets everything but public shop data', async () => {
    mockApi({ '/auth/logout': () => new Response(null, { status: 204 }) });
    const client = createQueryClient();
    const personal = [['account', 'orders'], ['admin', 'customers'], ['order', 'BS-1'], ['checkout', 'options'], ['gift-cards', 'purchase', 'GC-1'],
      ['attachment', '/x', null], ['support', 'guest', 'token'], ['product', 'test-runner', 'release'], ['cart']];
    const shop = [['home'], ['navigation'], ['site-info'], ['stores', 'list'], ['size-chart'], ['verify-email', 'token']];
    for (const key of [...personal, ...shop]) client.setQueryData(key, { saved: true });
    const wrapper = ({ children }: { children: ReactNode }) => <QueryClientProvider client={client}>{children}</QueryClientProvider>;
    const { result } = renderHook(() => useLogout(), { wrapper });
    await act(() => result.current.mutateAsync());
    for (const key of personal) expect(client.getQueryData(key), key.join('/')).toBeUndefined();
    for (const key of shop) expect(client.getQueryData(key), key.join('/')).toEqual({ saved: true });
    expect(client.getQueryData(['session'])).toEqual({ authenticated: false });
  });
});

describe('a session that ended (I38)', () => {
  it('sends the customer to sign in, and back to the same page after', async () => {
    let session: unknown = signedIn();
    mockApi({
      '/site': SITE, '/navigation': NAVIGATION, '/search/popular': { searches: [] },
      '/auth/session': () => session,
      '/account/addresses': () => {
        session = ANONYMOUS;
        return problem(401, 'UNAUTHENTICATED', 'Sign in to continue.');
      },
    });
    const router = createMemoryRouter(routes, { initialEntries: ['/account/addresses'] });
    render(<QueryClientProvider client={createQueryClient()}><RouterProvider router={router} /></QueryClientProvider>);
    expect(await screen.findByRole('heading', { level: 1, name: 'Sign in' })).toBeInTheDocument();
    await waitFor(() => expect(router.state.location.search).toBe('?next=%2Faccount%2Faddresses'));
  });

  it('is not mixed up with a wrong password', async () => {
    const calls = mockApi({
      '/auth/session': ANONYMOUS, '/auth/logout': () => problem(401, 'INVALID_CREDENTIALS', 'The email or password is incorrect.'),
    });
    const client = createQueryClient();
    client.setQueryData(['session'], signedIn());
    const wrapper = ({ children }: { children: ReactNode }) => <QueryClientProvider client={client}>{children}</QueryClientProvider>;
    const { result } = renderHook(() => useLogout(), { wrapper });
    await act(() => result.current.mutateAsync().catch(() => undefined));
    expect(calls.some((c) => c.pathname.endsWith('/auth/session'))).toBe(false);
  });
});

describe('the sign-in link on the register page', () => {
  it('remembers where the customer came from', async () => {
    mockApi({ '/site': SITE, '/navigation': NAVIGATION, '/auth/session': ANONYMOUS });
    const router = createMemoryRouter(routes, { initialEntries: ['/register?next=%2Fcheckout'] });
    render(<QueryClientProvider client={createQueryClient()}><RouterProvider router={router} /></QueryClientProvider>);
    const main = await screen.findByRole('main');
    expect(await within(main).findByRole('link', { name: 'Sign in' })).toHaveAttribute('href', '/sign-in?next=%2Fcheckout');
  });
});
