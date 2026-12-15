import { QueryClientProvider } from '@tanstack/react-query';
import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { createMemoryRouter } from 'react-router';
import { RouterProvider } from 'react-router/dom';
import { describe, expect, it } from 'vitest';
import { createQueryClient } from '@/app/queryClient';
import { routes } from '@/app/router';
import { ANONYMOUS, HOME, NAVIGATION, SITE, mockApi, problem, signedIn } from '@/test/apiMock';
import { safeNext } from './safeNext';

const SHELL = { '/site': SITE, '/navigation': NAVIGATION, '/content/home': HOME, '/search/popular': { searches: [] } };

function renderAt(path: string) {
  const router = createMemoryRouter(routes, { initialEntries: [path] });
  render(
    <QueryClientProvider client={createQueryClient()}>
      <RouterProvider router={router} />
    </QueryClientProvider>,
  );
  return router;
}

describe('safeNext', () => {
  it.each([
    ['/account/addresses', '/account/addresses'],
    ['/men?sort=newest', '/men?sort=newest'],
    [null, '/account'],
    ['https://evil.example', '/account'],
    ['//evil.example', '/account'],
    ['/\\evil.example', '/account'],
    ['/sign-in', '/account'],
  ])('%s → %s', (input, expected) => {
    expect(safeNext(input)).toBe(expected);
  });
});

describe('accounts', () => {
  it('sends visitors to sign in, then back to the page they wanted', async () => {
    let session: unknown = ANONYMOUS;
    mockApi({
      ...SHELL,
      '/auth/session': () => session,
      '/auth/login': () => {
        session = signedIn();
        return session;
      },
      '/account/addresses': [],
    });
    const router = renderAt('/account/addresses');

    expect(await screen.findByRole('heading', { level: 1, name: 'Sign in' })).toBeInTheDocument();
    expect(router.state.location.search).toBe('?next=%2Faccount%2Faddresses');

    const user = userEvent.setup();
    await user.type(screen.getByLabelText(/^Email/), 'avery@example.com');
    await user.type(screen.getByLabelText(/^Password/), 'Quiet-river-stone-42');
    await user.click(screen.getByRole('button', { name: 'Sign in' }));

    expect(await screen.findByRole('heading', { level: 1, name: 'Addresses' })).toBeInTheDocument();
    expect(router.state.location.pathname).toBe('/account/addresses');
    expect(await screen.findByRole('button', { name: /Account/ })).toBeInTheDocument();
  });

  it('shows one message for a wrong email or password', async () => {
    mockApi({
      ...SHELL,
      '/auth/session': ANONYMOUS,
      '/auth/login': () => problem(401, 'INVALID_CREDENTIALS', 'The email or password is incorrect.'),
    });
    renderAt('/sign-in');
    const user = userEvent.setup();
    await user.type(await screen.findByLabelText(/^Email/), 'avery@example.com');
    await user.type(screen.getByLabelText(/^Password/), 'wrong');
    await user.click(screen.getByRole('button', { name: 'Sign in' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('The email or password is incorrect.');
  });

  it('checks the form before calling the API', async () => {
    const calls = mockApi({ ...SHELL, '/auth/session': ANONYMOUS });
    renderAt('/register');
    const user = userEvent.setup();
    await user.click(await screen.findByRole('button', { name: 'Create account' }));
    expect(await screen.findAllByText('This field is required.')).toHaveLength(3);
    expect(screen.getByText('Use at least 12 characters.')).toBeInTheDocument();
    expect(calls.some((url) => url.pathname.endsWith('/auth/register'))).toBe(false);
  });

  it('puts server password errors on the password field', async () => {
    mockApi({
      ...SHELL,
      '/auth/session': ANONYMOUS,
      '/auth/register': () =>
        problem(400, 'VALIDATION_FAILED', 'Some fields are not valid.', [
          { field: 'password', code: 'Common', message: 'too common' },
        ]),
    });
    renderAt('/register');
    const user = userEvent.setup();
    await user.type(await screen.findByLabelText(/^First name/), 'Avery');
    await user.type(screen.getByLabelText(/^Last name/), 'Stone');
    await user.type(screen.getByLabelText(/^Email/), 'avery@example.com');
    await user.type(screen.getByLabelText(/^Password/), 'Password2026!');
    await user.click(screen.getByRole('button', { name: 'Create account' }));

    const field = screen.getByLabelText(/^Password/);
    await waitFor(() => expect(field).toHaveAttribute('aria-invalid', 'true'));
    expect(screen.getByText('This password is too common. Choose something harder to guess.')).toBeInTheDocument();
  });

  it('confirms registration without saying whether the email was new', async () => {
    mockApi({ ...SHELL, '/auth/session': ANONYMOUS, '/auth/register': () => new Response(null, { status: 202 }) });
    renderAt('/register');
    const user = userEvent.setup();
    await user.type(await screen.findByLabelText(/^First name/), 'Avery');
    await user.type(screen.getByLabelText(/^Last name/), 'Stone');
    await user.type(screen.getByLabelText(/^Email/), 'avery@example.com');
    await user.type(screen.getByLabelText(/^Password/), 'Quiet-river-stone-42');
    await user.click(screen.getByRole('button', { name: 'Create account' }));
    expect(await screen.findByRole('status')).toHaveTextContent('If avery@example.com can be used for a new account');
  });

  it('asks unverified customers to confirm their email', async () => {
    mockApi({
      ...SHELL,
      '/auth/session': signedIn({ emailVerified: false }),
      '/account/profile': { email: 'avery@example.com', emailVerified: false, firstName: 'Avery', lastName: 'Stone' },
    });
    renderAt('/account');
    expect(await screen.findByText(/Please confirm your email address/)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Send the link again' })).toBeInTheDocument();
    expect(await screen.findByLabelText(/^First name/)).toHaveValue('Avery');
    expect(screen.getByText('Not confirmed')).toBeInTheDocument();
  });
});
