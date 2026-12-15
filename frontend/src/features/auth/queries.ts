import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { api } from '@/lib/api';
import type { SessionView } from './types';

export const sessionQuery = {
  queryKey: ['session'] as const,
  queryFn: ({ signal }: { signal: AbortSignal }) => api<SessionView>('/auth/session', { signal }),
  staleTime: 60_000,
};

/** The signed-in user, or `authenticated: false`. Never errors for anonymous visitors. */
export function useSession() {
  return useQuery(sessionQuery);
}

/** Replaces the cached session and drops every cached account query (another user may sign in next). */
function useSessionUpdate() {
  const client = useQueryClient();
  return (session: SessionView) => {
    client.setQueryData(sessionQuery.queryKey, session);
    client.removeQueries({ queryKey: ['account'] });
  };
}

export interface LoginInput {
  email: string;
  password: string;
  rememberMe: boolean;
}

export function useLogin() {
  const update = useSessionUpdate();
  return useMutation({
    mutationFn: (input: LoginInput) => api<SessionView>('/auth/login', { method: 'POST', body: input }),
    onSuccess: update,
  });
}

export function useLogout() {
  const update = useSessionUpdate();
  return useMutation({
    mutationFn: () => api<undefined>('/auth/logout', { method: 'POST' }),
    onSuccess: () => update({ authenticated: false }),
  });
}

export interface RegisterInput {
  email: string;
  password: string;
  firstName: string;
  lastName: string;
}

export function useRegister() {
  return useMutation({
    mutationFn: (input: RegisterInput) => api<undefined>('/auth/register', { method: 'POST', body: input }),
  });
}

export function useVerifyEmail(token: string | null) {
  const update = useSessionUpdate();
  return useQuery({
    // A query, not a mutation: it runs once per token even if the page mounts twice.
    queryKey: ['verify-email', token] as const,
    queryFn: async () => {
      const session = await api<SessionView>('/auth/verify-email', { method: 'POST', body: { token } });
      update(session);
      return session;
    },
    enabled: Boolean(token),
    retry: false,
    staleTime: Infinity,
    gcTime: Infinity,
  });
}

export function useResendVerification() {
  return useMutation({
    mutationFn: () => api<undefined>('/auth/verify-email/resend', { method: 'POST' }),
  });
}

export function useForgotPassword() {
  return useMutation({
    mutationFn: (email: string) => api<undefined>('/auth/password/forgot', { method: 'POST', body: { email } }),
  });
}

export function useResetPassword() {
  return useMutation({
    mutationFn: (input: { token: string; password: string }) =>
      api<undefined>('/auth/password/reset', { method: 'POST', body: input }),
  });
}
