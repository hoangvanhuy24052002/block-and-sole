import { Link } from 'react-router';
import { useTranslation } from 'react-i18next';
import { Bell } from 'lucide-react';
import { useSession } from '@/features/auth/queries';
import { useUnreadCount } from './queries';

/**
 * Header bell for signed-in customers (D99): links to the notifications page and shows the unread count. The count
 * is part of the link's name for screen readers. Hidden for visitors and for accounts without notifications.
 */
export function NotificationBell() {
  const { t } = useTranslation();
  const { data } = useSession();
  const enabled = Boolean(data?.authenticated && data.user?.permissions.includes('account.manage'));
  const unread = useUnreadCount(enabled);
  if (!enabled) return null;
  const count = unread.data?.unread ?? 0;
  return (
    <Link to="/account/notifications" aria-label={t('notifications.bellLabel', { count })}
      className="relative rounded-control p-1.5 text-paper hover:bg-ink sm:p-2">
      <Bell aria-hidden="true" className="size-5" />
      {count > 0 && (
        <span aria-hidden="true"
          className="absolute -right-0.5 -top-0.5 grid h-5 min-w-5 place-items-center rounded-full bg-curb px-1 text-[11px] font-bold text-ink">
          {count > 99 ? '99+' : count}
        </span>
      )}
    </Link>
  );
}
