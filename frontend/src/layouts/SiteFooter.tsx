import { Link } from 'react-router';
import { useTranslation } from 'react-i18next';
import { LogoMark } from '@/components/brand/Logo';
import { Skeleton } from '@/components/ui/States';
import { useSiteInfo } from '@/features/site/useSiteInfo';

export function SiteFooter() {
  const { t } = useTranslation();
  const { data, isPending, isError } = useSiteInfo();

  return (
    <footer className="on-dark bg-charcoal text-paper">
      <div className="mx-auto flex max-w-[90rem] flex-col gap-8 px-4 py-12 sm:px-8 md:flex-row md:items-end md:justify-between">
        <div className="flex items-center gap-4">
          <LogoMark tone="light" className="size-10" />
          <p className="font-wide text-sm leading-5">{t('brand.slogan')}</p>
        </div>
        <nav aria-label={t('footer.help')} className="text-sm">
          <Link to="/track-order" className="font-semibold text-paper underline underline-offset-4">{t('footer.trackOrder')}</Link>
        </nav>
        <div className="flex flex-col gap-1.5 text-sm text-paper/80 md:text-right" aria-busy={isPending || undefined}>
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
              <p>{t('footer.copyright', { year: new Date().getFullYear(), currency: data.currency })}</p>
            </>
          )}
        </div>
      </div>
    </footer>
  );
}
