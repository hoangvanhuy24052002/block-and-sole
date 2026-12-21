import { useEffect, useRef, useState } from 'react';
import { Link, NavLink, useLocation } from 'react-router';
import { useTranslation } from 'react-i18next';
import { ChevronDown, ChevronRight, MapPin, Menu, Search } from 'lucide-react';
import { Wordmark } from '@/components/brand/Logo';
import { Dialog } from '@/components/ui/Dialog';
import { Skeleton } from '@/components/ui/States';
import { cn } from '@/lib/cn';
import { useSiteInfo } from '@/features/site/useSiteInfo';
import { useNavigation } from '@/features/catalog/queries';
import type { BrandLink, NavDepartment } from '@/features/catalog/types';
import { SearchBox } from '@/features/search/SearchBox';
import { AccountMenu } from '@/features/auth/AccountMenu';
import { LanguageSwitch } from '@/features/site/LanguageSwitch';
import { BagLink } from '@/features/cart/BagLink';
import { NotificationBell } from '@/features/notifications/NotificationBell';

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

/** Top-level menu entries, in the spec's order. Departments appear only when they have products. */
type MenuEntry =
  | { kind: 'link'; key: string; label: string; to: string; tone?: 'sale' }
  | { kind: 'department'; key: string; department: NavDepartment }
  | { kind: 'brands'; key: string; label: string; brands: BrandLink[] };

function useMenu(): { entries: MenuEntry[]; loading: boolean } {
  const { t } = useTranslation();
  const { data, isPending } = useNavigation();
  const departments = data?.departments ?? [];
  const entries: MenuEntry[] = [{ kind: 'link', key: 'new', label: t('nav.newArrivals'), to: '/new-arrivals' }];
  for (const path of ['men', 'women', 'kids', 'sneakers', 'clothing', 'accessories']) {
    const department = departments.find((d) => d.path === path);
    if (department) entries.push({ kind: 'department', key: path, department });
  }
  entries.push({ kind: 'brands', key: 'brands', label: t('nav.brands'), brands: data?.featuredBrands ?? [] });
  entries.push({ kind: 'link', key: 'releases', label: t('nav.releases'), to: '/releases' });
  entries.push({ kind: 'link', key: 'sale', label: t('nav.sale'), to: '/sale', tone: 'sale' });
  return { entries, loading: isPending };
}

/**
 * Black utility bar (search left, centred logo) and a white navigation row with mega menus. On
 * scroll it collapses to one slim row. The account menu (with the wishlist) and the bag are on the right.
 */
export function SiteHeader() {
  const { t } = useTranslation();
  const [scrolled, setScrolled] = useState(false);
  const [drawer, setDrawer] = useState(false);
  const [mobileSearch, setMobileSearch] = useState(false);
  const location = useLocation();

  useEffect(() => {
    const onScroll = () => setScrolled(window.scrollY > 24);
    onScroll();
    window.addEventListener('scroll', onScroll, { passive: true });
    return () => window.removeEventListener('scroll', onScroll);
  }, []);

  // Navigating closes the drawers (reset during render, not in an effect).
  const route = location.pathname + location.search;
  const [lastRoute, setLastRoute] = useState(route);
  if (lastRoute !== route) {
    setLastRoute(route);
    setDrawer(false);
    setMobileSearch(false);
  }

  return (
    <header className="sticky top-0 z-40">
      <div className="on-dark bg-charcoal text-paper">
        <div
          className={cn(
            'mx-auto grid max-w-[90rem] grid-cols-[1fr_auto_1fr] items-center gap-2 px-3 transition-[height] duration-200 sm:gap-4 sm:px-8',
            scrolled ? 'h-12' : 'h-14 lg:h-16',
          )}
        >
          <div className="flex items-center gap-1">
            <button
              type="button"
              className="rounded-control p-1.5 sm:p-2 lg:hidden"
              aria-label={t('nav.openMenu')}
              aria-haspopup="dialog"
              onClick={() => setDrawer(true)}
            >
              <Menu aria-hidden="true" className="size-5" />
            </button>
            <button
              type="button"
              className="rounded-control p-1.5 sm:p-2 lg:hidden"
              aria-label={t('search.open')}
              aria-haspopup="dialog"
              onClick={() => setMobileSearch(true)}
            >
              <Search aria-hidden="true" className="size-5" />
            </button>
            <div className="hidden w-full max-w-sm lg:block">
              <SearchBox />
            </div>
          </div>
          <Link to="/" aria-label={t('brand.homeLink')} className="rounded-control p-1">
            <Wordmark tone="light" className={cn('w-auto transition-[height] duration-200', scrolled ? 'h-3 sm:h-3.5' : 'h-3 sm:h-4 lg:h-5')} />
          </Link>
          <div className="flex items-center justify-end sm:gap-1">
            {/* Hidden on phones (the menu and footer have it). On a wrapper: `cn` does not merge classes, so `hidden`
                next to the switch's own `inline-flex` lost and the signed-in header overflowed 360 px. */}
            <div className="hidden sm:flex">
              <LanguageSwitch className="h-10 px-2 text-sm text-paper hover:bg-ink" />
            </div>
            <Link to="/stores" aria-label={t('stores.headerLink')}
              className="hidden h-10 items-center gap-2 rounded-control px-1.5 text-sm font-semibold text-paper hover:bg-ink sm:inline-flex sm:px-2">
              <MapPin className="size-5" aria-hidden="true" />
              <span className="hidden xl:inline">{t('stores.headerLink')}</span>
            </Link>
            <AccountMenu />
            <NotificationBell />
            <BagLink />
          </div>
        </div>
      </div>
      <DesktopNav compact={scrolled} />

      <Dialog open={drawer} onClose={() => setDrawer(false)} title={t('nav.menu')} variant="drawer">
        <MobileMenu />
      </Dialog>
      <Dialog open={mobileSearch} onClose={() => setMobileSearch(false)} title={t('search.label')} variant="drawer">
        <SearchBox tone="light" autoFocus onDone={() => setMobileSearch(false)} />
      </Dialog>
    </header>
  );
}

function DesktopNav({ compact }: { compact: boolean }) {
  const { t } = useTranslation();
  const { entries, loading } = useMenu();
  const [open, setOpen] = useState<string | null>(null);
  const navRef = useRef<HTMLElement>(null);
  const hoverTimer = useRef<number | undefined>(undefined);
  const location = useLocation();

  const route = location.pathname + location.search;
  const [lastRoute, setLastRoute] = useState(route);
  if (lastRoute !== route) {
    setLastRoute(route);
    setOpen(null);
  }

  useEffect(() => {
    if (!open) return;
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') {
        const trigger = navRef.current?.querySelector<HTMLButtonElement>(`[data-menu="${open}"]`);
        setOpen(null);
        trigger?.focus();
      }
    };
    const onDown = (e: PointerEvent) => {
      if (!navRef.current?.contains(e.target as Node)) setOpen(null);
    };
    document.addEventListener('keydown', onKey);
    document.addEventListener('pointerdown', onDown);
    return () => {
      document.removeEventListener('keydown', onKey);
      document.removeEventListener('pointerdown', onDown);
    };
  }, [open]);

  const hover = (key: string | null) => {
    window.clearTimeout(hoverTimer.current);
    hoverTimer.current = window.setTimeout(() => setOpen(key), key ? 120 : 200);
  };

  return (
    <nav
      ref={navRef}
      aria-label={t('nav.main')}
      className={cn('relative hidden border-b border-line bg-paper lg:block', compact && 'shadow-sm')}
      onPointerLeave={() => hover(null)}
    >
      <ul className={cn('mx-auto flex max-w-[90rem] items-center gap-1 px-6 transition-[height]', compact ? 'h-10' : 'h-12')}>
        {loading && <li><Skeleton className="h-4 w-96" /></li>}
        {!loading &&
          entries.map((entry) => (
            <li key={entry.key} onPointerEnter={() => hover(entry.kind === 'link' ? null : entry.key)}>
              {entry.kind === 'link' ? (
                <NavLink
                  to={entry.to}
                  className={({ isActive }) =>
                    cn(
                      'inline-flex h-9 items-center rounded-control px-3 text-[13px] font-semibold uppercase tracking-wide',
                      entry.tone === 'sale' ? 'text-brick' : 'text-ink',
                      isActive && 'underline decoration-2 underline-offset-[6px]',
                    )
                  }
                >
                  {entry.label}
                </NavLink>
              ) : (
                <button
                  type="button"
                  data-menu={entry.key}
                  aria-expanded={open === entry.key}
                  aria-controls={`mega-${entry.key}`}
                  onClick={() => setOpen((o) => (o === entry.key ? null : entry.key))}
                  className={cn(
                    'inline-flex h-9 items-center gap-1 rounded-control px-3 text-[13px] font-semibold uppercase tracking-wide',
                    open === entry.key && 'bg-offwhite',
                  )}
                >
                  {entry.kind === 'department' ? entry.department.name : entry.label}
                  <ChevronDown aria-hidden="true" className={cn('size-3.5 transition-transform', open === entry.key && 'rotate-180')} />
                </button>
              )}
            </li>
          ))}
      </ul>

      {entries.map((entry) =>
        entry.kind === 'link' ? null : (
          <div
            key={entry.key}
            id={`mega-${entry.key}`}
            hidden={open !== entry.key}
            onPointerEnter={() => hover(entry.key)}
            className="absolute inset-x-0 top-full border-b border-line bg-paper shadow-pop"
          >
            <div className="mx-auto grid max-w-[90rem] grid-cols-[14rem_1fr] gap-10 px-9 py-8">
              {entry.kind === 'department' ? (
                <DepartmentPanel department={entry.department} />
              ) : (
                <BrandsPanel brands={entry.brands} />
              )}
            </div>
          </div>
        ),
      )}
    </nav>
  );
}

function DepartmentPanel({ department }: { department: NavDepartment }) {
  const { t } = useTranslation();
  return (
    <>
      <div className="flex flex-col gap-3">
        <p className="font-wide text-2xl">{department.name}</p>
        <Link to={`/${department.path}`} className="text-sm font-semibold underline underline-offset-4">
          {t('nav.shopAll', { name: department.name })}
        </Link>
      </div>
      <ul className="columns-2 gap-8 md:columns-3 xl:columns-4">
        {department.children.map((c) => (
          <li key={c.path} className="break-inside-avoid">
            <Link to={`/${c.path}`} className="inline-block rounded-control py-1.5 text-sm hover:underline">
              {c.name}
            </Link>
          </li>
        ))}
      </ul>
    </>
  );
}

function BrandsPanel({ brands }: { brands: BrandLink[] }) {
  const { t } = useTranslation();
  return (
    <>
      <div className="flex flex-col gap-3">
        <p className="font-wide text-2xl">{t('nav.brands')}</p>
        <Link to="/brands" className="text-sm font-semibold underline underline-offset-4">
          {t('nav.allBrands')}
        </Link>
      </div>
      <div className="flex flex-col gap-3">
        <p className="text-xs font-bold uppercase tracking-[0.15em] text-steel">{t('nav.featuredBrands')}</p>
        <ul className="columns-2 gap-8 md:columns-4">
          {brands.map((b) => (
            <li key={b.slug}>
              <Link to={`/brands/${b.slug}`} className="inline-block rounded-control py-1.5 text-sm hover:underline">
                {b.name}
              </Link>
            </li>
          ))}
        </ul>
      </div>
    </>
  );
}

/** Slide-out navigation for small screens: one level at a time. */
function MobileMenu() {
  const { t } = useTranslation();
  const { entries, loading } = useMenu();
  const [openKey, setOpenKey] = useState<string | null>(null);
  const current = entries.find((e) => e.key === openKey);

  if (loading) return <Skeleton className="h-40 w-full" />;

  if (current && current.kind !== 'link') {
    const links =
      current.kind === 'department'
        ? [
            { to: `/${current.department.path}`, label: t('nav.shopAll', { name: current.department.name }) },
            ...current.department.children.map((c) => ({ to: `/${c.path}`, label: c.name })),
          ]
        : [{ to: '/brands', label: t('nav.allBrands') }, ...current.brands.map((b) => ({ to: `/brands/${b.slug}`, label: b.name }))];
    return (
      <div className="flex flex-col">
        <button
          type="button"
          onClick={() => setOpenKey(null)}
          className="mb-2 inline-flex items-center gap-1 self-start rounded-control py-2 text-sm font-semibold"
        >
          <ChevronRight aria-hidden="true" className="size-4 rotate-180" />
          {t('nav.back')}
        </button>
        <p className="font-wide mb-2 text-2xl">{current.kind === 'department' ? current.department.name : current.label}</p>
        <ul className="divide-y divide-line">
          {links.map((l) => (
            <li key={l.to}>
              <Link to={l.to} className="block py-3 text-base">{l.label}</Link>
            </li>
          ))}
        </ul>
      </div>
    );
  }

  return (
    <ul className="divide-y divide-line">
      {entries.map((e) => (
        <li key={e.key}>
          {e.kind === 'link' ? (
            <Link to={e.to} className={cn('block py-3 text-base font-semibold uppercase tracking-wide', e.tone === 'sale' && 'text-brick')}>
              {e.label}
            </Link>
          ) : (
            <button
              type="button"
              onClick={() => setOpenKey(e.key)}
              className="flex w-full items-center justify-between py-3 text-base font-semibold uppercase tracking-wide"
            >
              {e.kind === 'department' ? e.department.name : e.label}
              <ChevronRight aria-hidden="true" className="size-4" />
            </button>
          )}
        </li>
      ))}
      <li>
        <Link to="/stores" className="flex items-center gap-2 py-3 text-base font-semibold uppercase tracking-wide">
          <MapPin aria-hidden="true" className="size-4" />
          {t('stores.headerLink')}
        </Link>
      </li>
      <li>
        <LanguageSwitch variant="full" className="py-3 text-base" />
      </li>
    </ul>
  );
}

