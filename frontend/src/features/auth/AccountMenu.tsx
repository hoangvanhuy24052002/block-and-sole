import { Link, useNavigate } from 'react-router';
import { useTranslation } from 'react-i18next';
import { UserRound } from 'lucide-react';
import { DropdownMenu } from '@/components/ui/DropdownMenu';
import { toast } from '@/components/ui/toast-store';
import { errorMessage } from './formErrors';
import { canUseAdmin } from '@/features/admin/access';
import { lang } from '@/lib/locale';
import { useLogout, useSession } from './queries';

const HEADER_ICON =
  'inline-flex h-10 items-center gap-2 rounded-control px-1.5 text-sm font-semibold text-paper hover:bg-ink sm:px-2';

/** Header account control: "Sign in" for visitors, a menu with the account pages for customers. */
export function AccountMenu() {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const { data, isPending } = useSession();
  const logout = useLogout();

  if (isPending) return <span className="inline-block size-8 sm:size-10" aria-hidden="true" />;

  if (!data?.authenticated || !data.user) {
    return (
      <Link to="/sign-in" className={HEADER_ICON}>
        <UserRound className="size-5" aria-hidden="true" />
        <span className="hidden sm:inline">{t('auth.signInLink')}</span>
        <span className="sr-only sm:hidden">{t('auth.signInLink')}</span>
      </Link>
    );
  }

  const name = data.user.firstName;
  return (
    <DropdownMenu
      label={t('auth.account')}
      align="end"
      trigger={{
        className: HEADER_ICON,
        content: (
          <>
            <UserRound className="size-5" aria-hidden="true" />
            <span className="hidden max-w-32 truncate sm:inline">{t('auth.greeting', { name })}</span>
            {/* Accessible name starts with the visible greeting (WCAG 2.5.3). */}
            <span className="sr-only">{t('auth.account')}</span>
          </>
        ),
      }}
      items={[
        { id: 'profile', label: t('account.nav.profile'), onSelect: () => void navigate('/account') },
        { id: 'addresses', label: t('account.nav.addresses'), onSelect: () => void navigate('/account/addresses') },
        ...(data.user.permissions.includes('wishlist.manage')
          ? [{ id: 'wishlist', label: t('account.nav.wishlist'), onSelect: () => void navigate('/account/wishlist') }]
          : []),
        { id: 'security', label: t('account.nav.security'), onSelect: () => void navigate('/account/security') },
        ...(canUseAdmin(data.user)
          ? [{ id: 'admin', label: t('account.nav.admin'), onSelect: () => (lang() === 'fr' ? window.location.assign('/admin') : void navigate('/admin')) }]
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
