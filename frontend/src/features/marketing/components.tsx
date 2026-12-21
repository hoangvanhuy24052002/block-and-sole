import { useId, useState } from 'react';
import { Link } from 'react-router';
import { useTranslation } from 'react-i18next';
import { Button } from '@/components/ui/Button';
import { Checkbox } from '@/components/ui/Field';
import { ErrorState, Skeleton } from '@/components/ui/States';
import { toast } from '@/components/ui/toast-store';
import { errorMessage } from '@/features/auth/formErrors';
import { ApiError } from '@/lib/api';
import { useMarketingPreferences, useSaveMarketing, useSubscribe } from './queries';
import { TOPICS, type Topic, type TopicState } from './types';

const EMAIL = /^[^@\s]+@[^@\s]+\.[^@\s]+$/;

/** The footer sign-up (D101): one email field; a confirmation email follows, nothing is sent before it is opened. */
export function FooterSignUp() {
  const { t } = useTranslation();
  const id = useId();
  const [email, setEmail] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [sent, setSent] = useState(false);
  const subscribe = useSubscribe();

  if (sent) {
    return (
      <div role="status" className="grid gap-1 text-sm">
        <p className="font-semibold text-paper">{t('marketing.footer.sentTitle')}</p>
        <p className="text-paper/80">{t('marketing.footer.sentBody')}</p>
      </div>
    );
  }
  return (
    <form noValidate className="grid gap-2" aria-labelledby={`${id}-title`}
      onSubmit={(e) => {
        e.preventDefault();
        const value = email.trim();
        if (!EMAIL.test(value)) {
          setError(t('marketing.footer.invalid'));
          return;
        }
        setError(null);
        subscribe.mutate(value, {
          onSuccess: () => setSent(true),
          onError: (err) => setError(err instanceof ApiError && err.fieldErrors[0] ? err.fieldErrors[0].message : errorMessage(t, err)),
        });
      }}>
      <h2 id={`${id}-title`} className="text-xs font-bold tracking-widest text-mist uppercase">{t('marketing.footer.title')}</h2>
      <p className="text-sm text-paper/80" id={`${id}-hint`}>{t('marketing.footer.body')}</p>
      <div className="flex flex-wrap gap-2">
        <label htmlFor={`${id}-email`} className="sr-only">{t('marketing.footer.label')}</label>
        <input id={`${id}-email`} type="email" autoComplete="email" value={email} maxLength={254}
          placeholder={t('marketing.footer.placeholder')}
          aria-invalid={error ? true : undefined} aria-describedby={error ? `${id}-error` : `${id}-hint`}
          onChange={(e) => setEmail(e.target.value)}
          className="h-11 min-w-0 flex-1 basis-48 rounded-control border border-paper/40 bg-transparent px-3 text-paper placeholder:text-paper/60 focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-curb" />
        <Button type="submit" variant="inverse" loading={subscribe.isPending}>{t('marketing.footer.submit')}</Button>
      </div>
      {error && <p id={`${id}-error`} className="text-sm font-semibold text-curb">{error}</p>}
    </form>
  );
}

/** The account's marketing email choices, on the notification settings page (D101, D102). */
export function MarketingSection() {
  const { t } = useTranslation();
  const prefs = useMarketingPreferences();
  return (
    <section aria-labelledby="marketing-heading" className="flex flex-col gap-4">
      <div>
        <h2 id="marketing-heading" className="text-xl font-bold">{t('marketing.account.title')}</h2>
        <p className="mt-1 text-sm text-steel">{t('marketing.account.intro')}</p>
      </div>
      {prefs.isPending ? (
        <Skeleton className="h-40" />
      ) : prefs.isError ? (
        <ErrorState title={t('errors.loadFailed')} body={errorMessage(t, prefs.error)} onRetry={() => void prefs.refetch()} />
      ) : (
        <MarketingForm key={prefs.data.topics.map((s) => `${s.topic}${s.subscribed}${s.waiting}`).join()}
          topics={prefs.data.topics} verified={prefs.data.emailVerified} email={prefs.data.email} />
      )}
    </section>
  );
}

function MarketingForm({ topics, verified, email }: { topics: TopicState[]; verified: boolean; email: string }) {
  const { t } = useTranslation();
  const [on, setOn] = useState<Set<Topic>>(() => new Set(topics.filter((s) => s.subscribed && !s.waiting).map((s) => s.topic)));
  const save = useSaveMarketing();
  return (
    <form className="flex flex-col gap-4"
      onSubmit={(e) => {
        e.preventDefault();
        save.mutate(TOPICS.filter((topic) => on.has(topic)), {
          onSuccess: () => toast.success(t('marketing.account.saved')),
          onError: (error) => toast.error(errorMessage(t, error)),
        });
      }}>
      {!verified && (
        <p className="rounded-card border border-line bg-offwhite p-3 text-sm">{t('marketing.account.verifyFirst', { email })}</p>
      )}
      <fieldset className="rounded-card border border-line p-4">
        <legend className="px-1 font-semibold">{t('marketing.account.legend')}</legend>
        <ul className="grid gap-3">
          {topics.map((s) => (
            <li key={s.topic} className="grid gap-0.5">
              <Checkbox label={t(`marketing.topics.${s.topic}`)} checked={on.has(s.topic)}
                aria-describedby={`topic-${s.topic}-hint`}
                onChange={(e) => setOn((prev) => {
                  const next = new Set(prev);
                  if (e.target.checked) next.add(s.topic); else next.delete(s.topic);
                  return next;
                })} />
              <p id={`topic-${s.topic}-hint`} className="pl-8 text-sm text-steel">
                {t(`marketing.topicHints.${s.topic}`)}
                {s.waiting && <> {t('marketing.account.waiting')}</>}
              </p>
            </li>
          ))}
        </ul>
      </fieldset>
      <p className="text-sm text-steel">
        {t('marketing.account.leaveNote')}{' '}
        <Link to="/help/privacy" className="font-semibold text-ink underline underline-offset-4">{t('marketing.account.privacy')}</Link>
      </p>
      <div>
        <Button type="submit" loading={save.isPending}>{t('marketing.account.save')}</Button>
      </div>
    </form>
  );
}
