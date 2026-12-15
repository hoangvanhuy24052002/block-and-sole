import { CircleAlert, CircleCheck, Info, X } from 'lucide-react';
import { useTranslation } from 'react-i18next';
import { cn } from '@/lib/cn';
import { useToasts, type ToastTone } from './toast-store';

const ICONS: Record<ToastTone, typeof Info> = { info: Info, success: CircleCheck, error: CircleAlert };
const ACCENTS: Record<ToastTone, string> = { info: 'bg-paper', success: 'bg-moss', error: 'bg-brick' };

/**
 * Two live regions that always exist in the page, so screen readers announce new messages:
 * polite for info and success, assertive for errors.
 */
export function Toaster() {
  const { t } = useTranslation();
  const toasts = useToasts((s) => s.toasts);
  const dismiss = useToasts((s) => s.dismiss);

  const render = (tone: 'polite' | 'assertive') =>
    toasts
      .filter((item) => (item.tone === 'error') === (tone === 'assertive'))
      .map((item) => {
        const Icon = ICONS[item.tone];
        return (
          <div
            key={item.id}
            className="on-dark pointer-events-auto flex w-full animate-toast-in items-start gap-3 overflow-hidden rounded-card bg-charcoal py-3 pr-2 pl-0 text-paper shadow-pop"
          >
            <span className={cn('w-1 self-stretch', ACCENTS[item.tone])} aria-hidden="true" />
            <Icon className="mt-0.5 size-5 shrink-0" aria-hidden="true" />
            <p className="flex-1 text-sm leading-6">{item.message}</p>
            <button
              type="button"
              onClick={() => dismiss(item.id)}
              aria-label={t('a11y.dismissNotification')}
              className="inline-flex size-8 items-center justify-center rounded-control hover:bg-ink"
            >
              <X className="size-4" aria-hidden="true" />
            </button>
          </div>
        );
      });

  return (
    <section
      aria-label={t('a11y.notifications')}
      className="pointer-events-none fixed inset-x-4 bottom-4 z-50 flex flex-col items-stretch gap-2 sm:left-auto sm:w-96"
    >
      <div role="status" aria-live="polite" className="flex flex-col gap-2">
        {render('polite')}
      </div>
      <div role="alert" aria-live="assertive" className="flex flex-col gap-2">
        {render('assertive')}
      </div>
    </section>
  );
}
