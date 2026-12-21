import { QueryClientProvider } from '@tanstack/react-query';
import { render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { createMemoryRouter } from 'react-router';
import { RouterProvider } from 'react-router/dom';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { createQueryClient } from '@/app/queryClient';
import { routes } from '@/app/router';
import { otherLanguageHref, pathIn, setLangForTests } from '@/lib/locale';
import { SITE, mockApi, problem, signedIn } from '@/test/apiMock';

const CUSTOMER = signedIn();

function renderAt(path: string) {
  const router = createMemoryRouter(routes, { initialEntries: [path] });
  render(
    <QueryClientProvider client={createQueryClient()}>
      <RouterProvider router={router} />
    </QueryClientProvider>,
  );
  return router;
}

describe('language addresses (D110)', () => {
  afterEach(() => setLangForTests('en'));

  it('puts French pages under /fr and keeps the query and hash', () => {
    expect(pathIn('fr', '/')).toBe('/fr');
    expect(pathIn('fr', '/men/running')).toBe('/fr/men/running');
    expect(pathIn('en', '/men/running')).toBe('/men/running');
    expect(otherLanguageHref({ pathname: '/sale', search: '?sort=discount', hash: '#top' })).toBe('/fr/sale?sort=discount#top');
    setLangForTests('fr');
    expect(otherLanguageHref({ pathname: '/sale', search: '', hash: '' })).toBe('/sale');
  });

  it('shows a switch to French that goes to the same page', async () => {
    mockApi({ '/auth/session': { authenticated: false }, '/site': SITE });
    renderAt('/help/faq');
    const links = await screen.findAllByRole('link', { name: /Switch to Français|Français/ });
    expect(links.length).toBeGreaterThan(0);
    for (const link of links) expect(link).toHaveAttribute('href', '/fr/help/faq');
  });
});

describe('Account → Privacy (D113, D114)', () => {
  afterEach(() => vi.restoreAllMocks());

  it('lists what is still in progress instead of a delete button', async () => {
    mockApi({
      '/auth/session': CUSTOMER,
      '/site': SITE,
      '/account/deletion': { allowed: false, staff: false, orders: ['BS-1001'], returns: [] },
    });
    renderAt('/account/privacy');
    expect(await screen.findByRole('heading', { name: 'Privacy', level: 1 })).toBeInTheDocument();
    const note = await screen.findByRole('note');
    expect(within(note).getByRole('link', { name: 'BS-1001' })).toHaveAttribute('href', '/account/orders/BS-1001');
    expect(screen.queryByRole('button', { name: 'Delete my account' })).not.toBeInTheDocument();
  });

  it('asks for the password and the word DELETE, then signs out', async () => {
    const user = userEvent.setup();
    let deleted = false;
    mockApi({
      '/auth/session': () => (deleted ? { authenticated: false } : CUSTOMER),
      '/site': SITE,
      '/account/deletion': { allowed: true, staff: false, orders: [], returns: [] },
      '/account/delete': () => {
        deleted = true;
        return new Response(null, { status: 204 });
      },
    });
    const router = renderAt('/account/privacy');
    await user.click(await screen.findByRole('button', { name: 'Delete my account' }));
    const dialog = await screen.findByRole('dialog', { name: 'Delete your account?' });
    await user.type(within(dialog).getByLabelText(/Your password/), 'correct horse battery');
    await user.type(within(dialog).getByLabelText(/Type DELETE to confirm/), 'delete me');
    await user.click(within(dialog).getByRole('button', { name: 'Delete my account' }));
    expect(await within(dialog).findByText('Type DELETE in capital letters.')).toBeInTheDocument();
    expect(deleted).toBe(false);

    await user.clear(within(dialog).getByLabelText(/Type DELETE to confirm/));
    await user.type(within(dialog).getByLabelText(/Type DELETE to confirm/), 'DELETE');
    await user.click(within(dialog).getByRole('button', { name: 'Delete my account' }));
    await waitFor(() => expect(router.state.location.pathname).toBe('/'));
    expect(deleted).toBe(true);
    // The header no longer shows the account once the page has gone.
    expect(await screen.findAllByRole('link', { name: /Sign in/ })).not.toHaveLength(0);
  });

  it('puts a wrong password on the password field when downloading', async () => {
    const user = userEvent.setup();
    mockApi({
      '/auth/session': CUSTOMER,
      '/site': SITE,
      '/account/deletion': { allowed: true, staff: false, orders: [], returns: [] },
      '/account/data-export': () => problem(400, 'VALIDATION_FAILED', 'Some fields are not valid.',
        [{ field: 'password', code: 'Incorrect', message: 'The password is incorrect.' }]),
    });
    renderAt('/account/privacy');
    const download = await screen.findByRole('region', { name: 'Download my data' });
    await user.type(within(download).getByLabelText(/Your password/), 'wrong password');
    await user.click(screen.getByRole('button', { name: 'Download my data' }));
    expect(await screen.findByText('That password is incorrect.')).toBeInTheDocument();
  });
});
