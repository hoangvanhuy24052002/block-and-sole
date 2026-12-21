import { useLocation } from 'react-router';
import { useTranslation } from 'react-i18next';
import { Globe } from 'lucide-react';
import { useSession } from '@/features/auth/queries';
import { api } from '@/lib/api';
import { cn } from '@/lib/cn';
import { lang, otherLanguageHref } from '@/lib/locale';

/**
 * Moves to the same page in the other language (D110). A full page load: the language is fixed per load.
 * A signed-in person's choice is saved first, so their emails follow it; a failed save never blocks the switch.
 */
export function LanguageSwitch({ variant = 'short', className }: { variant?: 'short' | 'full'; className?: string }) {
  const { t } = useTranslation();
  const location = useLocation();
  const session = useSession();
  const target = lang() === 'fr' ? 'en' : 'fr';
  const href = otherLanguageHref(location);
  const name = target === 'fr' ? 'Français' : 'English';
  return (
    <a href={href} hrefLang={target === 'fr' ? 'fr-CA' : 'en-CA'}
      onClick={(e) => {
        if (!session.data?.authenticated || e.metaKey || e.ctrlKey || e.shiftKey || e.button !== 0) return;
        e.preventDefault();
        const save = api<undefined>('/account/language', { method: 'PUT', body: { locale: target } }).catch(() => undefined);
        void Promise.race([save, new Promise((resolve) => setTimeout(resolve, 1500))]).then(() => window.location.assign(href));
      }}
      className={cn('inline-flex items-center gap-1.5 rounded-control font-semibold', className)}>
      <Globe className="size-4" aria-hidden="true" />
      {/* The aria-label is in the page's language; the language's own name is marked with its language. */}
      {/* The visible "FR" or "EN" starts the accessible name (WCAG 2.5.3); the rest is for screen readers. */}
      {variant === 'short' ? (
        <>
          <span>{target.toUpperCase()}</span>
          <span className="sr-only">{t('language.switchTo', { language: name })}</span>
        </>
      ) : (
        <span lang={target === 'fr' ? 'fr-CA' : 'en-CA'}>{name}</span>
      )}
    </a>
  );
}
