import { MutationCache, QueryCache, QueryClient } from '@tanstack/react-query';
import { forgetPersonalData } from '@/features/auth/personalData';
import { sessionQuery } from '@/features/auth/queries';
import type { SessionView } from '@/features/auth/types';
import { ApiError } from '@/lib/api';

/** Retry network and server errors briefly; never retry client errors (4xx). */
function shouldRetry(failureCount: number, error: unknown) {
  if (error instanceof ApiError && error.status >= 400 && error.status < 500) return false;
  return failureCount < 2;
}

export function createQueryClient() {
  /** The server says nobody is signed in while this page thinks someone is: ask again, so account pages go to sign in (I38). */
  const checkSession = async (error: unknown) => {
    if (!(error instanceof ApiError) || error.code !== 'UNAUTHENTICATED') return;
    if (!client.getQueryData<SessionView>(sessionQuery.queryKey)?.authenticated) return;
    try {
      const session = await client.fetchQuery({ ...sessionQuery, staleTime: 0 });
      if (!session.authenticated) forgetPersonalData(client);
    } catch {
      // Offline or the server is down: the page shows its own error, and the next call asks again.
    }
  };
  const client = new QueryClient({
    mutationCache: new MutationCache({ onError: (error) => void checkSession(error) }),
    queryCache: new QueryCache({
      onError: (error) => {
        void checkSession(error);
        // Components show their own error state; unexpected errors are also logged.
        if (!(error instanceof ApiError)) console.error(error);
      },
    }),
    defaultOptions: {
      queries: { retry: shouldRetry, staleTime: 30_000, refetchOnWindowFocus: false },
      mutations: { retry: false },
    },
  });
  return client;
}
