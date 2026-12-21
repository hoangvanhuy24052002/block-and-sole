import { useState } from 'react';
import { Link, useNavigate } from 'react-router';
import { useTranslation } from 'react-i18next';
import { Bell } from 'lucide-react';
import { Button } from '@/components/ui/Button';
import { Checkbox } from '@/components/ui/Field';
import { EmptyState, ErrorState, Skeleton } from '@/components/ui/States';
import { toast } from '@/components/ui/toast-store';
import { cn } from '@/lib/cn';
import { usePageTitle } from '@/lib/usePageTitle';
import { errorMessage } from '@/features/auth/formErrors';
import { MarketingSection } from '@/features/marketing/components';
import {
  useMarkAllRead, useMarkRead, useNotifications, usePreferences, useSavePreferences,
  type Notification, type Preference,
} from '@/features/notifications/queries';
import { intlLocale } from '@/lib/locale';

function when(iso: string) {
  return new Date(iso).toLocaleString(intlLocale(), { dateStyle: 'medium', timeStyle: 'short' });
}

/** /account/notifications: in-app notifications, newest first, kept 90 days (D99). */
export function NotificationsPage() {
  const { t } = useTranslation();
  usePageTitle(t('notifications.title'));
  const [page, setPage] = useState(1);
  const list = useNotifications(page);
  const markRead = useMarkRead();
  const markAll = useMarkAllRead();
  const navigate = useNavigate();

  const open = (n: Notification) => {
    if (!n.read) markRead.mutate(n.id);
    if (n.link) void navigate(n.link);
  };

  if (list.isPending) {
    return <div aria-busy="true" className="flex flex-col gap-3"><Skeleton className="h-8 w-48" /><Skeleton className="h-24" /></div>;
  }
  if (list.isError) {
    return <ErrorState title={t('errors.loadFailed')} body={errorMessage(t, list.error)} onRetry={() => void list.refetch()} />;
  }
  const data = list.data;
  const pages = Math.max(1, Math.ceil(data.total / data.pageSize));
  return (
    <section aria-labelledby="notifications-heading" className="flex flex-col gap-6">
      <div className="flex flex-wrap items-end justify-between gap-4">
        <div>
          <h1 id="notifications-heading" className="text-2xl">{t('notifications.title')}</h1>
          <p className="mt-1 text-sm text-steel">{t('notifications.intro')}</p>
        </div>
        <div className="flex flex-wrap gap-3">
          {data.unread > 0 && (
            <Button variant="secondary" size="sm" loading={markAll.isPending} onClick={() => markAll.mutate()}>
              {t('notifications.markAll')}
            </Button>
          )}
          <Link to="/account/notifications/settings" className="self-center text-sm font-semibold underline underline-offset-4">
            {t('notifications.settings')}
          </Link>
        </div>
      </div>
      {data.items.length === 0 ? (
        <EmptyState icon={<Bell aria-hidden="true" className="size-8" />} title={t('notifications.emptyTitle')} body={t('notifications.emptyBody')} />
      ) : (
        <>
          <ul className="divide-y divide-line rounded-card border border-line">
            {data.items.map((n) => (
              <li key={n.id} className={cn('flex gap-3 p-4', !n.read && 'bg-offwhite')}>
                <span aria-hidden="true" className={cn('mt-1.5 size-2 shrink-0 rounded-full', n.read ? 'bg-transparent' : 'bg-curb')} />
                <div className="flex min-w-0 flex-1 flex-col gap-1">
                  <p className="flex flex-wrap items-baseline justify-between gap-2">
                    <span className="font-semibold">
                      {!n.read && <span className="sr-only">{t('notifications.unread')} </span>}
                      {n.title}
                    </span>
                    <time dateTime={n.createdAt} className="text-xs text-steel">{when(n.createdAt)}</time>
                  </p>
                  <p className="break-words text-sm text-steel">{n.body}</p>
                  <div className="mt-1 flex flex-wrap gap-4 text-sm font-semibold">
                    {n.link && (
                      <button type="button" className="underline underline-offset-4" onClick={() => open(n)}>
                        {t(`notifications.open.${n.topic}`)}
                      </button>
                    )}
                    {!n.read && (
                      <button type="button" className="underline underline-offset-4" onClick={() => markRead.mutate(n.id)}>
                        {t('notifications.markRead')}
                      </button>
                    )}
                  </div>
                </div>
              </li>
            ))}
          </ul>
          {pages > 1 && (
            <nav aria-label={t('notifications.pagination')} className="flex items-center justify-between gap-3">
              <Button variant="secondary" disabled={page <= 1} onClick={() => setPage(page - 1)}>{t('orders.previous')}</Button>
              <span className="text-sm text-steel">{t('orders.pageOf', { page, pages })}</span>
              <Button variant="secondary" disabled={page >= pages} onClick={() => setPage(page + 1)}>{t('orders.next')}</Button>
            </nav>
          )}
        </>
      )}
    </section>
  );
}

/** /account/notifications/settings: in-app and optional email switches by topic (D100). */
export function NotificationSettingsPage() {
  const { t } = useTranslation();
  usePageTitle(t('notifications.settingsTitle'));
  const prefs = usePreferences();
  return (
    <section aria-labelledby="prefs-heading" className="flex flex-col gap-6">
      <Link to="/account/notifications" className="text-sm font-semibold underline underline-offset-4">{t('notifications.back')}</Link>
      <div>
        <h1 id="prefs-heading" className="text-2xl">{t('notifications.settingsTitle')}</h1>
        <p className="mt-1 text-sm text-steel">{t('notifications.settingsIntro')}</p>
      </div>
      {prefs.isPending ? (
        <Skeleton className="h-48" />
      ) : prefs.isError ? (
        <ErrorState title={t('errors.loadFailed')} body={errorMessage(t, prefs.error)} onRetry={() => void prefs.refetch()} />
      ) : (
        <PreferencesForm initial={prefs.data} />
      )}
      <MarketingSection />
    </section>
  );
}

function PreferencesForm({ initial }: { initial: Preference[] }) {
  const { t } = useTranslation();
  const [rows, setRows] = useState(initial);
  const save = useSavePreferences();
  const set = (topic: Preference['topic'], change: Partial<Preference>) =>
    setRows((r) => r.map((p) => (p.topic === topic ? { ...p, ...change } : p)));
  return (
    <form className="flex flex-col gap-4"
      onSubmit={(e) => {
        e.preventDefault();
        save.mutate(rows.map(({ topic, inApp, email }) => ({ topic, inApp, email })), {
          onSuccess: (saved) => { setRows(saved); toast.success(t('notifications.saved')); },
          onError: (error) => toast.error(errorMessage(t, error)),
        });
      }}>
      <ul className="divide-y divide-line rounded-card border border-line">
        {rows.map((p) => (
          <li key={p.topic} className="flex flex-col gap-3 p-4">
            <fieldset className="flex flex-col gap-2">
              <legend className="font-semibold">{t(`notifications.topics.${p.topic}`)}</legend>
              <p className="text-sm text-steel">{t(`notifications.topicHints.${p.topic}`)}</p>
              <div className="flex flex-wrap gap-x-8 gap-y-2">
                <Checkbox label={t('notifications.inApp')} checked={p.inApp} onChange={(e) => set(p.topic, { inApp: e.target.checked })} />
                {p.emailOptional ? (
                  <Checkbox label={t('notifications.email')} checked={p.email} onChange={(e) => set(p.topic, { email: e.target.checked })} />
                ) : (
                  <p className="text-sm text-steel">{t('notifications.emailAlways')}</p>
                )}
              </div>
            </fieldset>
          </li>
        ))}
      </ul>
      <div>
        <Button type="submit" loading={save.isPending}>{t('notifications.save')}</Button>
      </div>
    </form>
  );
}
