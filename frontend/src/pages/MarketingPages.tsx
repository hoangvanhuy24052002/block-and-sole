import { useEffect, useRef, useState } from 'react';
import { Link } from 'react-router';
import { useTranslation } from 'react-i18next';
import { CheckCircle2, MailX } from 'lucide-react';
import { Button } from '@/components/ui/Button';
import { buttonClasses } from '@/components/ui/buttonStyles';
import { ErrorState, Skeleton } from '@/components/ui/States';
import { clearFragment } from '@/features/auth/safeNext';
import { errorMessage } from '@/features/auth/formErrors';
import { useFragmentToken } from '@/features/auth/useFragmentToken';
import { useConfirmSubscription, useUnsubscribe, useUnsubscribeLookup } from '@/features/marketing/queries';
import { TOPICS, type Topic } from '@/features/marketing/types';
import { usePageTitle } from '@/lib/usePageTitle';

function Shell({ title, children }: { title: string; children: React.ReactNode }) {
  return (
    <div className="mx-auto grid max-w-xl gap-6 px-4 py-12 sm:px-8 lg:py-16">
      <h1 className="font-display text-3xl font-extrabold uppercase sm:text-4xl">{title}</h1>
      {children}
    </div>
  );
}

/** /newsletter/confirm#token=…: the double opt-in link from a footer or guest sign-up (D101). */
export function ConfirmSubscriptionPage() {
  const { t } = useTranslation();
  usePageTitle(t('marketing.confirm.title'));
  const token = useFragmentToken();
  const confirm = useConfirmSubscription();
  const asked = useRef(false);
  useEffect(() => {
    if (token && !asked.current) {
      asked.current = true;
      confirm.mutate(token);
    }
  }, [token, confirm]);

  return (
    <Shell title={t('marketing.confirm.title')}>
      {!token ? (
        <ErrorState title={t('marketing.confirm.missingTitle')} body={t('marketing.confirm.missingBody')} />
      ) : confirm.isError ? (
        <ErrorState title={t('marketing.confirm.failedTitle')} body={errorMessage(t, confirm.error)} />
      ) : confirm.isSuccess ? (
        <div role="status" className="grid gap-4">
          <p className="flex items-center gap-2 text-lg font-semibold">
            <CheckCircle2 className="size-6 text-moss" aria-hidden="true" />{t('marketing.confirm.done')}
          </p>
          <p className="text-steel">
            {t('marketing.confirm.topics', {
              topics: confirm.data.topics.map((topic) => t(`marketing.topics.${topic}`)).join(', '),
            })}
          </p>
          <p className="text-steel">{t('marketing.confirm.leave')}</p>
          <Link to="/" className={buttonClasses('primary')}>{t('marketing.confirm.shop')}</Link>
        </div>
      ) : (
        <div aria-busy="true" className="grid gap-2"><Skeleton className="h-6 w-64" /><Skeleton className="h-6 w-48" /></div>
      )}
    </Shell>
  );
}

interface LinkParams {
  key: string | null;
  topic: Topic | null;
  all: boolean;
}

function readLink(): LinkParams {
  const params = new URLSearchParams(window.location.hash.replace(/^#/, ''));
  const key = params.get('key');
  const topic = params.get('topic');
  return {
    key: key && /^[A-Za-z0-9_-]{20,60}$/.test(key) ? key : null,
    topic: topic && (TOPICS as readonly string[]).includes(topic) ? (topic as Topic) : null,
    all: params.get('all') === '1',
  };
}

/**
 * /unsubscribe#key=…: the link in every marketing email (D102). Nothing changes until the person presses a button,
 * so a mail scanner opening the link does not unsubscribe anyone; mail apps use the one-click address instead.
 */
export function UnsubscribePage() {
  const { t } = useTranslation();
  usePageTitle(t('marketing.unsubscribe.title'));
  const [link] = useState(readLink);
  useEffect(() => {
    if (link.key) clearFragment();
  }, [link.key]);
  const view = useUnsubscribeLookup(link.key);
  const leave = useUnsubscribe(link.key);
  const [done, setDone] = useState<'one' | 'all' | null>(null);

  if (!link.key) {
    return (
      <Shell title={t('marketing.unsubscribe.title')}>
        <ErrorState title={t('marketing.unsubscribe.badTitle')} body={t('marketing.unsubscribe.badBody')} />
      </Shell>
    );
  }
  const topic: Topic | null = link.topic ?? view.data?.campaignTopic ?? null;
  return (
    <Shell title={t('marketing.unsubscribe.title')}>
      {view.isPending ? (
        <div aria-busy="true" className="grid gap-2"><Skeleton className="h-6 w-64" /><Skeleton className="h-11 w-48" /></div>
      ) : view.isError ? (
        <ErrorState title={t('marketing.unsubscribe.badTitle')} body={errorMessage(t, view.error)} />
      ) : (
        <div className="grid gap-5">
          <p className="text-steel">{t('marketing.unsubscribe.for', { email: view.data.email })}</p>
          {done && (
            <p role="status" className="flex items-center gap-2 rounded-card border border-line bg-offwhite p-3 font-semibold">
              <MailX className="size-5" aria-hidden="true" />
              {done === 'all' ? t('marketing.unsubscribe.doneAll') : t('marketing.unsubscribe.doneOne')}
            </p>
          )}
          {view.data.topics.length === 0 ? (
            !done && <p className="font-semibold">{t('marketing.unsubscribe.nothing')}</p>
          ) : (
            <>
              <div>
                <p className="font-semibold">{t('marketing.unsubscribe.current')}</p>
                <ul className="mt-2 list-inside list-disc text-steel">
                  {view.data.topics.map((s) => <li key={s}>{t(`marketing.topics.${s}`)}</li>)}
                </ul>
              </div>
              {leave.isError && <p role="alert" className="text-sm font-semibold text-brick">{errorMessage(t, leave.error)}</p>}
              <div className="flex flex-wrap gap-3">
                {topic && view.data.topics.includes(topic) && !link.all && (
                  <Button loading={leave.isPending && leave.variables?.topic === topic}
                    onClick={() => leave.mutate({ topic }, { onSuccess: () => setDone('one') })}>
                    {t('marketing.unsubscribe.leaveTopic', { topic: t(`marketing.topics.${topic}`) })}
                  </Button>
                )}
                <Button variant={topic && !link.all ? 'secondary' : 'primary'} loading={leave.isPending && !!leave.variables?.all}
                  onClick={() => leave.mutate({ all: true }, { onSuccess: () => setDone('all') })}>
                  {t('marketing.unsubscribe.leaveAll')}
                </Button>
              </div>
            </>
          )}
          <p className="text-sm text-steel">
            {t('marketing.unsubscribe.service')}{' '}
            <Link to="/account/notifications/settings" className="font-semibold text-ink underline underline-offset-4">
              {t('marketing.unsubscribe.manage')}
            </Link>
          </p>
        </div>
      )}
    </Shell>
  );
}
