import type { ReactNode } from 'react';
import { Navigate, useLocation } from 'react-router';
import { useTranslation } from 'react-i18next';
import { ErrorState, Skeleton } from '@/components/ui/States';
import { ApiError } from '@/lib/api';
import { useSession } from './queries';
import { needsMfa } from './types';

/**
 * Shows its children to signed-in users and sends everyone else to sign in, then back here. Staff who
 * still owe the two-step code go to that step first.
 */
export function RequireAuth({ children }: { children: ReactNode }) {
  const { t } = useTranslation();
  const { data, isPending, isError, error, refetch } = useSession();
  const location = useLocation();

  if (isPending) {
    return (
      <div aria-busy="true" className="mx-auto max-w-5xl px-4 py-12 sm:px-8">
        <Skeleton className="h-10 w-64" />
        <Skeleton className="mt-8 h-64 w-full" />
      </div>
    );
  }
  if (isError) {
    return (
      <ErrorState
        title={t('errors.serverTitle')}
        body={t('errors.loadFailed')}
        onRetry={() => void refetch()}
        requestId={error instanceof ApiError ? error.requestId : undefined}
      />
    );
  }
  if (!data.authenticated) {
    const next = location.pathname + location.search;
    return <Navigate to={`/sign-in?next=${encodeURIComponent(next)}`} replace />;
  }
  if (needsMfa(data.user)) {
    const next = location.pathname + location.search;
    return <Navigate to={`/sign-in/two-step?next=${encodeURIComponent(next)}`} replace />;
  }
  return <>{children}</>;
}
