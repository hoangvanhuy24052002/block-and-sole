import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { api } from '@/lib/api';
import type { MfaSetup, MfaStatus, RecoveryCodesResult, SessionView } from './types';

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
    // The bag changes with the account (a guest bag is combined into it at sign-in).
    void client.resetQueries({ queryKey: ['cart'] });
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
  /** The unticked "Email me news and offers" box (D101). */
  marketingOptIn?: boolean;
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

/** A staff member accepts an emailed invitation by choosing a password (Phase 9). */
export function useAcceptInvitation() {
  return useMutation({
    mutationFn: (input: { token: string; password: string }) =>
      api<undefined>('/auth/invitations/accept', { method: 'POST', body: input }),
  });
}

export function useConfirmEmailChange(token: string | null) {
  const update = useSessionUpdate();
  return useQuery({
    // Like useVerifyEmail: one request per token, even if the page mounts twice.
    queryKey: ['confirm-email', token] as const,
    queryFn: async () => {
      const session = await api<SessionView>('/auth/email/confirm', { method: 'POST', body: { token } });
      update(session);
      return session;
    },
    enabled: Boolean(token),
    retry: false,
    staleTime: Infinity,
    gcTime: Infinity,
  });
}

// ------------------------------------------------------------------ staff two-step sign-in

const mfaKey = ['account', 'mfa'] as const;

export function useMfaStatus(enabled = true) {
  return useQuery({
    queryKey: mfaKey,
    queryFn: ({ signal }) => api<MfaStatus>('/auth/mfa', { signal }),
    enabled,
  });
}

export function useStartMfaSetup() {
  return useMutation({
    mutationFn: () => api<MfaSetup>('/auth/mfa/setup', { method: 'POST' }),
  });
}

export function useConfirmMfaSetup() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (code: string) =>
      api<RecoveryCodesResult>('/auth/mfa/setup/confirm', { method: 'POST', body: { code } }),
    onSuccess: (result) => {
      // Keep account queries: the person stays the same, only the permissions grow.
      client.setQueryData(sessionQuery.queryKey, result.session);
      void client.invalidateQueries({ queryKey: mfaKey });
    },
  });
}

export function useVerifyMfa() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (input: { code: string } | { recoveryCode: string }) =>
      api<SessionView>('/auth/mfa/verify', { method: 'POST', body: input }),
    onSuccess: (session) => {
      client.setQueryData(sessionQuery.queryKey, session);
      void client.invalidateQueries({ queryKey: ['account'] });
    },
  });
}

export function useNewRecoveryCodes() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: () => api<string[]>('/auth/mfa/recovery-codes', { method: 'POST' }),
    onSuccess: () => void client.invalidateQueries({ queryKey: mfaKey }),
  });
}
