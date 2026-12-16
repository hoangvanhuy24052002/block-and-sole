import '@/i18n/admin';
import { useState, type ReactNode } from 'react';
import { Link, Navigate, NavLink, Outlet, ScrollRestoration, useLocation, useNavigate } from 'react-router';
import { useTranslation } from 'react-i18next';
import { ExternalLink, Menu, ShieldAlert, UserRound } from 'lucide-react';
import { LogoMark } from '@/components/brand/Logo';
import { IconButton } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { DropdownMenu } from '@/components/ui/DropdownMenu';
import { ErrorState, Skeleton } from '@/components/ui/States';
import { toast } from '@/components/ui/toast-store';
import { ADMIN_GROUPS, allowedAdminNav, hasPermission, type AdminNavItem } from '@/features/admin/nav';
import { errorMessage } from '@/features/auth/formErrors';
import { useLogout, useSession } from '@/features/auth/queries';
import { needsMfa, type SessionUser } from '@/features/auth/types';
import { SkipLink } from '@/layouts/StorefrontLayout';
import { ApiError } from '@/lib/api';
import { cn } from '@/lib/cn';
import { usePageTitle } from '@/lib/usePageTitle';

/**
 * /admin: charcoal sidebar grouped by area, slim white top bar, pages on off-white (spec section 2, admin.png).
 * Only signed-in staff who passed two-step sign-in and hold at least one admin permission get in; the API
 * checks the permission again on every request.
 */
export function AdminLayout() {
  return (
    <RequireStaff>
      {(user) => <AdminShell user={user} />}
    </RequireStaff>
  );
}

function RequireStaff({ children }: { children: (user: SessionUser) => ReactNode }) {
  const { t } = useTranslation();
  const { data, isPending, isError, error, refetch } = useSession();
  const location = useLocation();
  const next = encodeURIComponent(location.pathname + location.search);

  if (isPending) {
    return (
      <div aria-busy="true" className="min-h-dvh bg-offwhite p-8">
        <Skeleton className="h-10 w-64" />
        <Skeleton className="mt-8 h-64 w-full" />
      </div>
    );
  }
  if (isError) {
    return (
      <ErrorState
        title={t('errors.serverTitle')}
        body={t('errors.loadFailed')}
        onRetry={() => void refetch()}
        requestId={error instanceof ApiError ? error.requestId : undefined}
      />
    );
  }
  if (!data.authenticated || !data.user) return <Navigate to={`/sign-in?next=${next}`} replace />;
  if (needsMfa(data.user)) return <Navigate to={`/sign-in/two-step?next=${next}`} replace />;
  if (allowedAdminNav(data.user).length === 0) return <NoAdminAccess />;
  return <>{children(data.user)}</>;
}

function NoAdminAccess() {
  const { t } = useTranslation();
  usePageTitle(t('admin.forbidden.title'));
  return (
    <main id="main" className="grid min-h-dvh place-items-center bg-offwhite p-6">
      <div className="max-w-md rounded-card border border-line bg-paper p-8 text-center">
        <ShieldAlert className="mx-auto size-10" aria-hidden="true" />
        <h1 className="mt-4 font-display text-2xl font-extrabold">{t('admin.forbidden.title')}</h1>
        <p className="mt-2 text-steel">{t('admin.forbidden.body')}</p>
        <Link to="/" className="mt-6 inline-block font-semibold underline underline-offset-4">{t('admin.viewStore')}</Link>
      </div>
    </main>
  );
}

function AdminShell({ user }: { user: SessionUser }) {
  const { t } = useTranslation();
  const [menuOpen, setMenuOpen] = useState(false);
  const items = allowedAdminNav(user);

  return (
    <div className="min-h-dvh bg-offwhite lg:flex">
      <SkipLink />
      {/* The charcoal column runs the full page height; the menu inside it stays in view while scrolling. */}
      <aside className="hidden w-64 shrink-0 bg-charcoal text-paper lg:block" aria-label={t('admin.navLabel')}>
        <div className="sticky top-0 flex h-dvh flex-col">
          <SidebarBrand />
          <AdminNav items={items} />
        </div>
      </aside>
      <div className="min-w-0 flex-1">

      <header className="sticky top-0 z-20 flex h-16 items-center gap-3 border-b border-line bg-paper px-4 sm:px-6 lg:px-8">
        <IconButton label={t('admin.openMenu')} className="lg:hidden" onClick={() => setMenuOpen(true)}>
          <Menu className="size-5" aria-hidden="true" />
        </IconButton>
        <p className="font-display text-lg font-extrabold lg:hidden">{t('admin.title')}</p>
        <div className="ml-auto flex items-center gap-2">
          <Link to="/" className="inline-flex h-10 items-center gap-2 rounded-control px-3 text-sm font-semibold hover:bg-offwhite">
            <ExternalLink className="size-4" aria-hidden="true" />
            <span className="hidden sm:inline">{t('admin.viewStore')}</span>
            <span className="sr-only sm:hidden">{t('admin.viewStore')}</span>
          </Link>
          <AdminUserMenu user={user} />
        </div>
      </header>

      <Dialog open={menuOpen} onClose={() => setMenuOpen(false)} title={t('admin.title')} variant="drawer">
        <div className="-mx-6 -my-5 min-h-full bg-charcoal py-4 text-paper">
          <AdminNav items={items} onNavigate={() => setMenuOpen(false)} />
        </div>
      </Dialog>

      <main id="main" tabIndex={-1} className="mx-auto max-w-7xl px-4 py-8 focus:outline-none sm:px-6 lg:px-8">
        <Outlet />
      </main>
      </div>
      <ScrollRestoration />
    </div>
  );
}

function SidebarBrand() {
  const { t } = useTranslation();
  return (
    <Link to="/admin" className="flex h-16 shrink-0 items-center gap-3 border-b border-paper/10 px-6">
      <LogoMark tone="light" className="h-7 w-auto" />
      <span className="font-display text-lg font-extrabold">{t('admin.title')}</span>
    </Link>
  );
}

function AdminNav({ items, onNavigate }: { items: AdminNavItem[]; onNavigate?: () => void }) {
  const { t } = useTranslation();
  return (
    <nav aria-label={t('admin.navLabel')} className="flex-1 overflow-y-auto px-3 py-5">
      {ADMIN_GROUPS.map((group) => {
        const groupItems = items.filter((item) => item.group === group);
        if (groupItems.length === 0) return null;
        return (
          <div key={group} className="mb-6">
            <h2 className="px-3 pb-2 text-xs font-bold tracking-widest text-mist uppercase">{t(`admin.groups.${group}`)}</h2>
            <ul className="grid gap-1">
              {groupItems.map((item) => (
                <li key={item.id}>
                  <NavLink
                    to={item.path}
                    onClick={onNavigate}
                    className={({ isActive }) =>
                      cn(
                        'flex h-11 items-center gap-3 rounded-control border-l-4 px-3 text-base font-semibold',
                        isActive ? 'border-curb bg-ink text-paper' : 'border-transparent text-paper/85 hover:bg-ink/60 hover:text-paper',
                      )
                    }
                  >
                    <item.icon className="size-5 shrink-0" aria-hidden="true" />
                    {t(`admin.nav.${item.id}`)}
                  </NavLink>
                </li>
              ))}
            </ul>
          </div>
        );
      })}
    </nav>
  );
}

function AdminUserMenu({ user }: { user: SessionUser }) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const logout = useLogout();
  return (
    <DropdownMenu
      label={t('auth.account')}
      align="end"
      trigger={{
        className: 'inline-flex h-10 items-center gap-2 rounded-control px-2 text-sm font-semibold hover:bg-offwhite',
        content: (
          <>
            <span className="grid size-8 place-items-center rounded-full bg-ink text-paper">
              <UserRound className="size-4" aria-hidden="true" />
            </span>
            <span className="hidden max-w-40 truncate sm:inline">{`${user.firstName} ${user.lastName}`}</span>
            <span className="sr-only">{t('auth.account')}</span>
          </>
        ),
      }}
      items={[
        ...(hasPermission(user, 'account.manage')
          ? [{ id: 'security', label: t('account.nav.security'), onSelect: () => void navigate('/account/security') }]
          : []),
        {
          id: 'sign-out',
          label: t('auth.signOut'),
          onSelect: () =>
            logout.mutate(undefined, {
              onSuccess: () => {
                toast.info(t('auth.signedOut'));
                void navigate('/');
              },
              onError: (error) => toast.error(errorMessage(t, error)),
            }),
        },
      ]}
    />
  );
}

/** /admin itself opens the first page this person may use. */
export function AdminHome() {
  const { data } = useSession();
  const first = allowedAdminNav(data?.user)[0];
  return first ? <Navigate to={first.path} replace /> : null;
}

/** Wraps a page that needs a permission (or any one of several); staff without it see a clear message instead. */
export function RequirePermission({ permission, children }: { permission: string | readonly string[]; children: ReactNode }) {
  const { t } = useTranslation();
  const { data } = useSession();
  const needed = typeof permission === 'string' ? [permission] : permission;
  if (!needed.some((p) => hasPermission(data?.user, p))) {
    return (
      <div className="rounded-card border border-line bg-paper p-8">
        <h1 className="font-display text-2xl font-extrabold">{t('admin.forbidden.title')}</h1>
        <p className="mt-2 text-steel">{t('admin.forbidden.page')}</p>
      </div>
    );
  }
  return <>{children}</>;
}
