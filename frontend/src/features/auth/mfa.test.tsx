import { QueryClientProvider } from '@tanstack/react-query';
import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { createMemoryRouter } from 'react-router';
import { RouterProvider } from 'react-router/dom';
import { describe, expect, it } from 'vitest';
import { createQueryClient } from '@/app/queryClient';
import { routes } from '@/app/router';
import { ANONYMOUS, HOME, NAVIGATION, SITE, mockApi, problem, signedIn } from '@/test/apiMock';

const SHELL = { '/site': SITE, '/navigation': NAVIGATION, '/content/home': HOME, '/search/popular': { searches: [] } };
const PROFILE = { email: 'avery@example.com', emailVerified: true, firstName: 'Avery', lastName: 'Stone' };

function renderAt(path: string) {
  const router = createMemoryRouter(routes, { initialEntries: [path] });
  render(
    <QueryClientProvider client={createQueryClient()}>
      <RouterProvider router={router} />
    </QueryClientProvider>,
  );
  return router;
}

describe('staff two-step sign-in', () => {
  it('asks staff for a code after the password, then continues to the page they wanted', async () => {
    let session: unknown = ANONYMOUS;
    mockApi({
      ...SHELL,
      '/auth/session': () => session,
      '/auth/login': () => {
        session = signedIn({ mfa: 'CODE_REQUIRED', permissions: [] });
        return session;
      },
      '/auth/mfa/verify': () => {
        session = signedIn({ mfa: 'VERIFIED' });
        return session;
      },
      '/account/addresses': [],
    });
    const router = renderAt('/account/addresses');
    const user = userEvent.setup();
    await user.type(await screen.findByLabelText(/^Email/), 'avery@example.com');
    await user.type(screen.getByLabelText(/^Password/), 'Quiet-river-stone-42');
    await user.click(screen.getByRole('button', { name: 'Sign in' }));

    expect(await screen.findByRole('heading', { level: 1, name: 'Enter your code' })).toBeInTheDocument();
    expect(router.state.location.pathname).toBe('/sign-in/two-step');

    // Checked in the browser first: six digits, spaces ignored.
    await user.type(screen.getByLabelText(/^6-digit code/), '12a');
    await user.click(screen.getByRole('button', { name: 'Continue' }));
    expect(await screen.findByText('Enter the 6 digits from your authenticator app.')).toBeInTheDocument();

    await user.clear(screen.getByLabelText(/^6-digit code/));
    await user.type(screen.getByLabelText(/^6-digit code/), '123 456');
    await user.click(screen.getByRole('button', { name: 'Continue' }));
    expect(await screen.findByRole('heading', { level: 1, name: 'Addresses' })).toBeInTheDocument();
  });

  it('explains a wrong code and offers a recovery code instead', async () => {
    mockApi({
      ...SHELL,
      '/auth/session': signedIn({ mfa: 'CODE_REQUIRED', permissions: [] }),
      '/auth/mfa/verify': () => problem(400, 'VALIDATION_FAILED', 'Some fields are not valid.',
        [{ field: 'recoveryCode', code: 'Incorrect', message: 'x' }]),
    });
    renderAt('/account');
    const user = userEvent.setup();
    await user.click(await screen.findByRole('button', { name: 'Use a recovery code instead' }));
    await user.type(screen.getByLabelText(/^Recovery code/), 'abcde-fghjk');
    await user.click(screen.getByRole('button', { name: 'Continue' }));
    expect(await screen.findByText('That recovery code didn’t work or was already used.')).toBeInTheDocument();
  });

  it('walks a new staff member through connecting an app and saving recovery codes', async () => {
    let session: unknown = signedIn({ mfa: 'SETUP_REQUIRED', permissions: [] });
    mockApi({
      ...SHELL,
      '/auth/session': () => session,
      '/auth/mfa/setup': { key: 'JBSWY3DPEHPK3PXPJBSWY3DPEHPK3PXP', uri: 'otpauth://totp/Block%20%26%20Sole:a?secret=JBSWY3DPEHPK3PXP' },
      '/auth/mfa/setup/confirm': () => {
        session = signedIn({ mfa: 'VERIFIED' });
        return { codes: ['abcde-fghjk', 'mnpqr-stuvw'], session };
      },
      '/account/profile': PROFILE,
    });
    const router = renderAt('/account');
    const user = userEvent.setup();
    expect(await screen.findByRole('heading', { level: 1, name: 'Set up two-step sign-in' })).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Show QR code' }));
    expect(await screen.findByRole('img', { name: 'QR code for your authenticator app' })).toBeInTheDocument();
    expect(screen.getByTestId('mfa-key')).toHaveTextContent('JBSW Y3DP EHPK 3PXP');

    await user.type(screen.getByLabelText(/^6-digit code/), '654321');
    await user.click(screen.getByRole('button', { name: 'Turn on two-step sign-in' }));
    expect(await screen.findByRole('heading', { name: 'Save your recovery codes' })).toBeInTheDocument();
    expect(screen.getByText('abcde-fghjk')).toBeInTheDocument();

    const next = screen.getByRole('button', { name: 'Continue' });
    expect(next).toBeDisabled();
    await user.click(screen.getByLabelText('I saved my recovery codes'));
    await user.click(next);
    expect(await screen.findByRole('heading', { level: 1, name: 'Profile' })).toBeInTheDocument();
    expect(router.state.location.pathname).toBe('/account');
  });

  it('shows customers no two-step section', async () => {
    mockApi({ ...SHELL, '/auth/session': signedIn() });
    renderAt('/account/security');
    expect(await screen.findByRole('heading', { name: 'Password' })).toBeInTheDocument();
    expect(screen.queryByRole('heading', { name: 'Two-step sign-in' })).not.toBeInTheDocument();
  });

  it('lets verified staff see their recovery codes count', async () => {
    mockApi({
      ...SHELL,
      '/auth/session': signedIn({ mfa: 'VERIFIED' }),
      '/auth/mfa': { mfa: 'VERIFIED', enrolled: true, recoveryCodesLeft: 2 },
    });
    renderAt('/account/security');
    expect(await screen.findByText('2 recovery codes left.')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Get new recovery codes' })).toBeInTheDocument();
  });
});

describe('email change', () => {
  it('sends a link to the new address from the profile page', async () => {
    mockApi({
      ...SHELL,
      '/auth/session': signedIn(),
      '/account/profile': PROFILE,
      '/account/email': () => new Response(null, { status: 202 }),
    });
    renderAt('/account');
    const user = userEvent.setup();
    await user.click(await screen.findByRole('button', { name: 'Change email' }));
    await user.type(screen.getByLabelText(/^New email address/), 'new@example.com');
    await user.type(screen.getByLabelText(/^Current password/), 'Quiet-river-stone-42');
    await user.click(screen.getByRole('button', { name: 'Send confirmation link' }));
    expect(await screen.findByText(/we sent a confirmation link to it/)).toHaveTextContent('new@example.com');
  });
});
