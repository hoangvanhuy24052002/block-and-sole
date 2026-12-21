import { Outlet, ScrollRestoration } from 'react-router';
import { useTranslation } from 'react-i18next';
import { AnnouncementBar, SiteHeader } from './SiteHeader';
import { SiteFooter } from './SiteFooter';
import { BagDrawer } from '@/features/cart/BagDrawer';

/** null on a reload (restore by address); otherwise a key nothing was saved under, so the page starts at the top. */
const FRESH_LOAD_KEY = typeof performance !== 'undefined'
  && (performance.getEntriesByType('navigation')[0] as PerformanceNavigationTiming | undefined)?.type === 'reload'
  ? null : `load-${Date.now()}`;

export function SkipLink() {
  const { t } = useTranslation();
  return (
    <a
      href="#main"
      className="sr-only z-[60] rounded-control bg-curb px-4 py-3 font-semibold text-ink focus:not-sr-only focus:fixed focus:top-3 focus:left-3"
    >
      {t('a11y.skipToContent')}
    </a>
  );
}

export function StorefrontLayout() {
  return (
    <div className="flex min-h-dvh flex-col">
      <SkipLink />
      <AnnouncementBar />
      <SiteHeader />
      {/* At least a screen tall: while a page loads, the footer waits below the fold instead of jumping down. */}
      <main id="main" tabIndex={-1} className="min-h-svh flex-1 focus:outline-none">
        <Outlet />
      </main>
      <SiteFooter />
      <BagDrawer />
      {/* Every freshly loaded page has the key "default", so keying by it would bring back the previous page's
          scroll position when another address is opened in the same tab. Fresh loads are keyed by their address. */}
      {/* React Router keys every freshly loaded page "default", so a new address opened in the same tab would get
          the previous page's scroll position. As in a browser: a reload comes back to the same place, any other
          fresh load starts at the top. */}
      <ScrollRestoration getKey={(location) => (location.key === 'default' ? FRESH_LOAD_KEY ?? location.pathname : location.key)} />
    </div>
  );
}
