import { Link } from 'react-router';
import { useTranslation } from 'react-i18next';
import { LogoMark } from '@/components/brand/Logo';
import { Skeleton } from '@/components/ui/States';
import { FooterSignUp } from '@/features/marketing/components';
import { LanguageSwitch } from '@/features/site/LanguageSwitch';
import { useFooter } from '@/features/site/content';
import { useSiteInfo } from '@/features/site/useSiteInfo';

/** A store path opens in the app; an https address opens in a new tab and says so. */
function FooterLink({ label, href, lang }: { label: string; href: string; lang?: string }) {
  const { t } = useTranslation();
  const linkClass = 'text-paper/80 underline-offset-4 hover:text-paper hover:underline';
  if (href.startsWith('/')) return <Link to={href} lang={lang} className={linkClass}>{label}</Link>;
  return (
    <a href={href} target="_blank" rel="noopener noreferrer" lang={lang} className={linkClass}>
      {label}<span className="sr-only"> {t('footer.newTab')}</span>
    </a>
  );
}

export function SiteFooter() {
  const { t } = useTranslation();
  const { data, isPending, isError } = useSiteInfo();
  const footer = useFooter();

  return (
    <footer className="on-dark bg-charcoal text-paper">
      <div className="mx-auto grid max-w-[90rem] gap-10 px-4 py-12 sm:px-8 lg:grid-cols-[minmax(0,1.2fr)_minmax(0,2fr)]">
        <div className="grid content-start gap-5">
          <div className="flex items-center gap-4">
            <LogoMark tone="light" className="size-10" />
            <p className="font-wide text-sm leading-5">{t('brand.slogan')}</p>
          </div>
          <div className="grid gap-1.5 text-sm text-paper/80" aria-busy={isPending || undefined}>
            {isPending && (
              <>
                <Skeleton className="h-4 w-56 bg-ink" />
                <Skeleton className="h-4 w-40 bg-ink" />
              </>
            )}
            {isError && <p>{t('footer.unavailable')}</p>}
            {data && (
              <>
                <p>
                  {t('footer.contact')}{' '}
                  <a href={`mailto:${data.supportEmail}`} className="font-semibold text-paper underline underline-offset-4">
                    {data.supportEmail}
                  </a>
                </p>
                {data.phone && (
                  <p>
                    {t('footer.phone')}{' '}
                    <a href={`tel:${data.phone.replace(/[^+0-9]/g, '')}`} className="font-semibold text-paper underline underline-offset-4">
                      {data.phone}
                    </a>
                  </p>
                )}
                {data.address && <address className="whitespace-pre-line not-italic">{data.address}</address>}
              </>
            )}
          </div>
          {data && data.social.length > 0 && (
            <ul className="flex flex-wrap gap-x-4 gap-y-2 text-sm" aria-label={t('footer.social')}>
              {data.social.map((s) => (
                <li key={s.network}>
                  <FooterLink label={t(`footer.networks.${s.network}`)} href={s.url} />
                </li>
              ))}
            </ul>
          )}
          <FooterSignUp />
        </div>

        <div className="grid gap-8 sm:grid-cols-3">
          {footer.data?.columns.map((column) => (
            <nav key={column.column} aria-labelledby={`footer-${column.column}`}>
              <h2 id={`footer-${column.column}`} className="mb-3 text-xs font-bold tracking-widest text-mist uppercase">
                {t(`footer.columns.${column.column}`)}
              </h2>
              <ul className="grid gap-2 text-sm">
                {column.links.map((link) => (
                  <li key={`${link.label}-${link.href}`}><FooterLink {...link} /></li>
                ))}
              </ul>
            </nav>
          ))}
          {footer.isError && (
            <nav aria-label={t('footer.help')} className="text-sm">
              <FooterLink label={t('footer.trackOrder')} href="/track-order" />
            </nav>
          )}
        </div>
      </div>
      <div className="border-t border-ink">
        <div className="mx-auto flex max-w-[90rem] flex-wrap items-center justify-between gap-3 px-4 py-4 sm:px-8">
          <p className="text-xs text-paper/70">
            {t('footer.copyright', { year: new Date().getFullYear(), currency: data?.currency ?? 'CAD' })}
          </p>
          <LanguageSwitch variant="full" className="text-sm text-paper underline-offset-4 hover:underline" />
        </div>
      </div>
    </footer>
  );
}
