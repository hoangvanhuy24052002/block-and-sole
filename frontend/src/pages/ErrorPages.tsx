import { useEffect } from 'react';
import { Link, isRouteErrorResponse, useNavigate, useRouteError } from 'react-router';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { LogoMark } from '@/components/brand/Logo';
import { buttonClasses } from '@/components/ui/buttonStyles';
import { ApiError, api } from '@/lib/api';
import { lang } from '@/lib/locale';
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

/** An old product, brand or category address (renamed since) leads to the new one (D48, D115). */
function useMovedAddress() {
  const navigate = useNavigate();
  const path = window.location.pathname;
  const moved = useQuery({
    queryKey: ['seo-redirect', path],
    queryFn: () => api<{ path: string }>(`/seo/redirect?path=${encodeURIComponent(path)}`),
    enabled: /^\/(fr\/)?(products|brands)\/[^/]+$|^\/(fr\/)?[a-z0-9-]+(\/[a-z0-9-]+)?$/.test(path),
    retry: false,
    staleTime: Infinity,
  });
  const to = moved.data?.path;
  useEffect(() => {
    if (!to) return;
    // The answer carries the /fr prefix; the router adds it itself.
    const inRouter = lang() === 'fr' ? to.replace(/^\/fr(?=\/|$)/, '') || '/' : to;
    navigate(inRouter + window.location.search, { replace: true });
  }, [to, navigate]);
  return moved.isPending && moved.fetchStatus !== 'idle';
}

export function NotFoundPage() {
  const { t } = useTranslation();
  const checking = useMovedAddress();
  if (checking) return null;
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
