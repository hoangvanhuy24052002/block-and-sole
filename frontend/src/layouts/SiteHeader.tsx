import { useEffect, useState } from 'react';
import { Link } from 'react-router';
import { useTranslation } from 'react-i18next';
import { Wordmark } from '@/components/brand/Logo';
import { Skeleton } from '@/components/ui/States';
import { cn } from '@/lib/cn';
import { useSiteInfo } from '@/features/site/useSiteInfo';

/** Thin bar above the header. Text is managed in admin; an empty value hides it. */
export function AnnouncementBar() {
  const { data, isPending } = useSiteInfo();
  if (isPending) {
    return (
      <div className="flex h-9 items-center justify-center bg-ink" aria-hidden="true">
        <Skeleton className="h-3 w-64 bg-charcoal" />
      </div>
    );
  }
  if (!data?.announcement) return null;
  return (
    <p className="flex min-h-9 items-center justify-center bg-ink px-4 py-2 text-center text-xs font-medium tracking-wide text-paper">
      {data.announcement}
    </p>
  );
}

/**
 * Black utility bar with the centred logo. It slims down once the page scrolls.
 * Search (left), account, wishlist and bag (right) and the navigation row are added by the
 * phases that build those features, so the header never shows a control that does nothing.
 */
export function SiteHeader() {
  const { t } = useTranslation();
  const [scrolled, setScrolled] = useState(false);

  useEffect(() => {
    const onScroll = () => setScrolled(window.scrollY > 24);
    onScroll();
    window.addEventListener('scroll', onScroll, { passive: true });
    return () => window.removeEventListener('scroll', onScroll);
  }, []);

  return (
    <header className="on-dark sticky top-0 z-40 bg-charcoal text-paper">
      <div
        className={cn(
          'mx-auto grid max-w-[90rem] grid-cols-[1fr_auto_1fr] items-center px-4 transition-[height] duration-200 sm:px-8',
          scrolled ? 'h-12' : 'h-16 lg:h-[4.5rem]',
        )}
      >
        <div />
        <Link to="/" aria-label={t('brand.homeLink')} className="rounded-control p-1">
          <Wordmark tone="light" className={cn('w-auto transition-[height] duration-200', scrolled ? 'h-3.5' : 'h-4 lg:h-5')} />
        </Link>
        <div />
      </div>
    </header>
  );
}
