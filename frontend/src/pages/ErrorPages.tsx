import { Link, isRouteErrorResponse, useRouteError } from 'react-router';
import { useTranslation } from 'react-i18next';
import { LogoMark } from '@/components/brand/Logo';
import { buttonClasses } from '@/components/ui/buttonStyles';
import { ApiError } from '@/lib/api';
import { usePageTitle } from '@/lib/usePageTitle';

function ErrorLayout({ code, title, body, requestId }: { code: string; title: string; body: string; requestId?: string | undefined }) {
  const { t } = useTranslation();
  usePageTitle(title);
  return (
    <div className="mx-auto flex max-w-3xl flex-col items-start gap-6 px-4 py-20 sm:px-8 md:py-28">
      <div className="flex items-center gap-4">
        <LogoMark className="size-10" />
        <span className="font-wide text-5xl text-ink md:text-7xl">{code}</span>
      </div>
      <h1 className="text-3xl">{title}</h1>
      <p className="max-w-xl text-lg text-steel">{body}</p>
      {requestId && <p className="text-sm text-steel">{t('errors.reference', { id: requestId })}</p>}
      <Link to="/" className={buttonClasses('primary', 'lg')}>
        {t('errors.backHome')}
      </Link>
    </div>
  );
}

export function NotFoundPage() {
  const { t } = useTranslation();
  return <ErrorLayout code="404" title={t('errors.notFoundTitle')} body={t('errors.notFoundBody')} />;
}

/** Route error boundary: 404 for unknown routes, 500 for anything thrown while rendering or loading. */
export function RouteErrorPage() {
  const { t } = useTranslation();
  const error = useRouteError();

  if (isRouteErrorResponse(error) && error.status === 404) {
    return <NotFoundPage />;
  }
  if (!(error instanceof ApiError)) {
    console.error(error);
  }
  return (
    <ErrorLayout
      code="500"
      title={t('errors.serverTitle')}
      body={error instanceof ApiError && error.code === 'NETWORK_ERROR' ? t('errors.network') : t('errors.serverBody')}
      requestId={error instanceof ApiError ? error.requestId : undefined}
    />
  );
}
