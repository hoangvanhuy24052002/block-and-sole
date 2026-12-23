import { Link } from 'react-router';
import { useTranslation } from 'react-i18next';
import { buttonClasses } from '@/components/ui/buttonStyles';
import { ErrorState, Skeleton } from '@/components/ui/States';
import { cn } from '@/lib/cn';
import { usePageTitle } from '@/lib/usePageTitle';
import { useSession } from '@/features/auth/queries';
import { useHome } from '@/features/catalog/queries';
import type { HomeMedia, HomeSection } from '@/features/catalog/types';
import { ProductImage } from '@/features/catalog/components/ProductImage';
import { ProductRail } from '@/features/catalog/components/ProductRail';
import { RecentlyViewed } from '@/features/catalog/components/RecentlyViewed';

/**
 * A 3 x 3 block grid with one block "lit", the same idea as the logo mark and the size picker.
 * `lit` is the index (0–8) of the highlighted block.
 */
function BlockMark({ lit, className, blockClass, litClass }: { lit: number; className?: string; blockClass: string; litClass: string }) {
  return (
    <div aria-hidden="true" className={cn('grid grid-cols-3 grid-rows-3', className)}>
      {Array.from({ length: 9 }, (_, i) => (
        <div key={i} className={i === lit ? litClass : blockClass} />
      ))}
    </div>
  );
}

/** Homepage: admin-managed campaign sections plus live catalogue rails. Empty rails hide themselves. */
export function HomePage() {
  const { t } = useTranslation();
  usePageTitle(t('home.title'));
  const home = useHome();

  if (home.error) {
    return (
      <div className="mx-auto max-w-[90rem] px-4 py-16 sm:px-8">
        <ErrorState title={t('errors.loadFailed')} body={home.error.message} onRetry={() => void home.refetch()} />
      </div>
    );
  }
  if (!home.data) {
    return (
      <div aria-busy="true">
        <Skeleton className="h-[34rem] w-full" />
      </div>
    );
  }

  const { sections, newArrivals, trending, upcoming, sale, categories, featuredBrands } = home.data;
  const hasHero = sections.some((s) => s.type === 'HERO');
  // Editorials alternate photo side: the second, fourth… put the photo on the right.
  const editorials = sections.filter((s) => s.type === 'EDITORIAL').map((s) => s.key);

  const render = (section: HomeSection) => {
    const viewAll = t('home.viewAll');
    switch (section.type) {
      case 'HERO':
        return <Hero key={section.key} section={section} />;
      case 'EDITORIAL':
        return <Editorial key={section.key} section={section} flip={editorials.indexOf(section.key) % 2 === 1} />;
      case 'BANNER':
        return <Banner key={section.key} section={section} />;
      case 'NEW_ARRIVALS':
        return <ProductRail key={section.key} id="new-arrivals" title={section.headline} intro={section.body} products={newArrivals} viewAllHref="/new-arrivals" viewAllLabel={viewAll} />;
      case 'TRENDING':
        return <ProductRail key={section.key} id="trending" title={section.headline} intro={section.body} products={trending} />;
      case 'SALE':
        return <ProductRail key={section.key} id="sale" title={section.headline} intro={section.body} products={sale} viewAllHref="/sale" viewAllLabel={viewAll} />;
      case 'UPCOMING':
        return upcoming.length > 0 && (
          // Secondary and sale text get light colours here: the usual ones are too faint on black.
          <div key={section.key} className="on-dark bg-ink text-paper [--color-brick:var(--color-curb)] [--color-steel:var(--color-line)]">
            <ProductRail id="releases" title={section.headline} intro={section.body} products={upcoming} viewAllHref="/releases" viewAllLabel={viewAll} />
          </div>
        );
      case 'CATEGORIES':
        return categories.length > 0 && (
          <section key={section.key} aria-labelledby="shop-by-category" className="mx-auto max-w-[90rem] px-4 py-12 sm:px-8 md:py-16">
            <h2 id="shop-by-category" className="mb-6 text-2xl md:text-3xl">{section.headline}</h2>
            {section.body && <p className="-mt-4 mb-6 text-steel">{section.body}</p>}
            <ul className="grid grid-cols-2 gap-4 md:grid-cols-3 lg:grid-cols-6">
              {categories.map((c) => (
                <li key={c.path}>
                  <Link to={`/${c.path}`} className="group flex flex-col gap-2">
                    <span className="block aspect-square overflow-hidden bg-offwhite">
                      <ProductImage image={c.image} alt="" sizes="(min-width: 1024px) 15vw, (min-width: 768px) 31vw, 46vw" className="transition-transform duration-300 group-hover:scale-105" />
                    </span>
                    <span className="text-sm font-semibold uppercase tracking-wide group-hover:underline">{c.name}</span>
                  </Link>
                </li>
              ))}
            </ul>
          </section>
        );
      case 'REWARDS':
        return <RewardsInvitation key={section.key} section={section} />;
      case 'BRANDS':
        return featuredBrands.length > 0 && (
          <section key={section.key} aria-labelledby="featured-brands" className="mx-auto max-w-[90rem] px-4 py-12 sm:px-8 md:py-16">
            <div className="mb-6 flex items-end justify-between">
              <h2 id="featured-brands" className="text-2xl md:text-3xl">{section.headline}</h2>
              <Link to="/brands" className="text-sm font-semibold underline underline-offset-4">{t('nav.allBrands')}</Link>
            </div>
            <ul className="grid grid-cols-2 gap-px bg-line ring-1 ring-line sm:grid-cols-3 lg:grid-cols-5">
              {featuredBrands.map((b) => (
                <li key={b.slug} className="bg-paper">
                  <Link to={`/brands/${b.slug}`} className="font-wide flex h-24 items-center justify-center px-3 text-center text-sm hover:bg-curb md:h-28 md:text-base">
                    {b.name}
                  </Link>
                </li>
              ))}
            </ul>
          </section>
        );
    }
  };

  return (
    <>
      {!hasHero && <h1 className="sr-only">{t('home.title')}</h1>}
      {sections.map((section) => section.lang
        // English shown on a French page until the block has French (D112): marked so screen readers say it right.
        ? <div key={section.key} lang={section.lang} className="contents">{render(section)}</div>
        : render(section))}
      <RecentlyViewed />
    </>
  );
}

/** Block & Sole Rewards invitation: members go to their points, everyone else to the program page. */
function RewardsInvitation({ section }: { section: HomeSection }) {
  const { t } = useTranslation();
  const { data: session } = useSession();
  const member = session?.user?.permissions.includes('rewards.use') ?? false;
  return (
    <section aria-labelledby="rewards-invitation" className="mx-auto max-w-[90rem] px-4 py-12 sm:px-8 md:py-16">
      <div className="grid items-center gap-8 rounded-card bg-offwhite p-6 sm:p-10 md:grid-cols-[1fr_auto]">
        <div className="flex flex-col gap-4">
          <h2 id="rewards-invitation" className="text-2xl md:text-3xl">{section.headline}</h2>
          {section.body && <p className="max-w-2xl text-steel">{section.body}</p>}
          <div className="flex flex-wrap gap-3">
            <Link to={member ? '/account/rewards' : '/rewards'} className={buttonClasses('primary')}>
              {member ? t('home.rewards.mine') : t('home.rewards.learn')}
            </Link>
          </div>
        </div>
        <BlockMark lit={4} className="hidden size-36 gap-1.5 md:grid" blockClass="bg-line" litClass="bg-ink" />
      </div>
    </section>
  );
}

function Hero({ section }: { section: HomeSection }) {
  return (
    <section aria-labelledby="hero-title" className="grid md:min-h-[clamp(34rem,calc(100dvh-7.25rem),54rem)] md:grid-cols-2">
      <div className="relative flex flex-col justify-end gap-5 bg-offwhite px-6 pt-16 pb-10 sm:px-10 md:pt-24 md:pb-14 md:pl-28 lg:pl-32">
        {section.verticalText && (
          <p aria-hidden="true" className="font-wide hidden text-lg text-ink md:absolute md:top-10 md:bottom-10 md:left-9 md:block md:text-vertical md:whitespace-nowrap lg:text-xl">
            {section.verticalText}
          </p>
        )}
        {section.eyebrow && <p className="text-xs font-bold uppercase tracking-[0.2em] text-steel">{section.eyebrow}</p>}
        <h1 id="hero-title" className="font-wide max-w-[12ch] text-display text-ink [overflow-wrap:normal]">{section.headline}</h1>
        {section.body && <p className="max-w-md text-lg text-steel">{section.body}</p>}
        {section.ctaLabel && section.ctaHref && (
          <Link to={section.ctaHref} className={cn(buttonClasses('primary', 'lg'), 'self-start')}>{section.ctaLabel}</Link>
        )}
      </div>
      <div className="relative flex aspect-[4/3] flex-col justify-between overflow-hidden bg-curb p-6 sm:p-10 md:aspect-auto">
        {section.primary ? (
          <Photo media={section.primary} priority sizes="(min-width: 768px) 50vw, 100vw" />
        ) : (
          <BlockMark lit={2} className="absolute bottom-6 left-6 aspect-square w-[46%] max-w-[19rem] gap-[7%] sm:bottom-10 sm:left-10" blockClass="bg-ink" litClass="bg-paper" />
        )}
        {section.panelTitle && (
          <p aria-hidden="true" className={cn('font-wide relative self-end text-right text-3xl leading-none lg:text-5xl', section.primary ? 'text-paper drop-shadow' : 'text-ink')}>
            {section.panelTitle}
          </p>
        )}
      </div>
    </section>
  );
}

function Editorial({ section, flip }: { section: HomeSection; flip: boolean }) {
  return (
    <section aria-labelledby={`ed-${section.key}`} className="mx-auto max-w-[90rem] px-4 py-12 sm:px-8 md:py-16">
      <div className={cn('grid overflow-hidden md:grid-cols-2', flip && 'md:[&>*:first-child]:order-2')}>
        <div className="relative aspect-[4/3] bg-charcoal md:aspect-auto md:min-h-[28rem]">
          {section.primary ? (
            <Photo media={section.primary} sizes="(min-width: 768px) 45vw, 100vw" />
          ) : (
            <BlockMark lit={4} className="absolute inset-0 m-auto aspect-square w-1/3 gap-[7%]" blockClass="bg-steel" litClass="bg-curb" />
          )}
        </div>
        <div className="flex flex-col justify-center gap-4 bg-offwhite p-8 md:p-14">
          {section.eyebrow && <p className="text-xs font-bold uppercase tracking-[0.2em] text-steel">{section.eyebrow}</p>}
          <h2 id={`ed-${section.key}`} className="font-wide text-2xl sm:text-3xl md:text-5xl">{section.headline}</h2>
          {section.body && <p className="max-w-md text-steel">{section.body}</p>}
          {section.ctaLabel && section.ctaHref && (
            <Link to={section.ctaHref} className={cn(buttonClasses('primary', 'md'), 'self-start')}>{section.ctaLabel}</Link>
          )}
        </div>
      </div>
    </section>
  );
}

/** A full-width strip for a short campaign message, such as a weekend offer. */
function Banner({ section }: { section: HomeSection }) {
  return (
    <section aria-labelledby={`banner-${section.key}`} className="bg-curb">
      <div className="mx-auto flex max-w-[90rem] flex-col gap-4 px-4 py-8 sm:px-8 md:flex-row md:items-center md:justify-between">
        <div>
          <h2 id={`banner-${section.key}`} className="font-wide text-2xl text-ink md:text-3xl">{section.headline}</h2>
          {section.body && <p className="mt-1 max-w-2xl text-ink">{section.body}</p>}
        </div>
        {section.ctaLabel && section.ctaHref && (
          <Link to={section.ctaHref} className={cn(buttonClasses('primary', 'md'), 'self-start md:self-center')}>{section.ctaLabel}</Link>
        )}
      </div>
    </section>
  );
}

/** Campaign photo with its credit (the Unsplash License does not require it, but we credit anyway). */
function Photo({ media, sizes, priority = false }: { media: HomeMedia; sizes: string; priority?: boolean }) {
  return (
    <figure className="absolute inset-0">
      <img
        src={media.url}
        srcSet={media.srcSet}
        sizes={sizes}
        width={media.width}
        height={media.height}
        alt={media.alt}
        loading={priority ? 'eager' : 'lazy'}
        fetchPriority={priority ? 'high' : 'auto'}
        className="size-full object-cover"
      />
      {media.credit && (
        <figcaption className="absolute right-2 bottom-2 rounded-control bg-ink/70 px-2 py-0.5 text-[10px] text-paper">
          {media.creditUrl ? (
            <a href={media.creditUrl} target="_blank" rel="noopener noreferrer" className="underline">{media.credit}</a>
          ) : (
            media.credit
          )}
        </figcaption>
      )}
    </figure>
  );
}
