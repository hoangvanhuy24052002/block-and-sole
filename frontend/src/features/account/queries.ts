import { useCallback, useEffect, useRef } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { api, apiDownload } from '@/lib/api';
import { sessionQuery } from '@/features/auth/queries';
import type { Address, AddressInput, Profile, ProfileInput } from './types';

const profileKey = ['account', 'profile'] as const;
const addressesKey = ['account', 'addresses'] as const;

export function useProfile() {
  return useQuery({
    queryKey: profileKey,
    queryFn: ({ signal }) => api<Profile>('/account/profile', { signal }),
  });
}

export function useUpdateProfile() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (input: ProfileInput) => api<Profile>('/account/profile', { method: 'PUT', body: input }),
    onSuccess: (profile) => {
      client.setQueryData(profileKey, profile);
      // The header greets the user by first name.
      void client.invalidateQueries({ queryKey: sessionQuery.queryKey });
    },
  });
}

export function useChangePassword() {
  return useMutation({
    mutationFn: (input: { currentPassword: string; newPassword: string }) =>
      api<undefined>('/account/password', { method: 'POST', body: input }),
  });
}

export function useAddresses() {
  return useQuery({
    queryKey: addressesKey,
    queryFn: ({ signal }) => api<Address[]>('/account/addresses', { signal }),
  });
}

function useAddressMutation<T>(fn: (input: T) => Promise<unknown>) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: fn,
    onSuccess: () => client.invalidateQueries({ queryKey: addressesKey }),
  });
}

export function useSaveAddress() {
  return useAddressMutation(({ id, input }: { id?: number; input: AddressInput }) =>
    id === undefined
      ? api<Address>('/account/addresses', { method: 'POST', body: input })
      : api<Address>(`/account/addresses/${id}`, { method: 'PUT', body: input }),
  );
}

export function useDeleteAddress() {
  return useAddressMutation((id: number) => api<undefined>(`/account/addresses/${id}`, { method: 'DELETE' }));
}

export function useMakeDefaultAddress() {
  return useAddressMutation((id: number) => api<Address>(`/account/addresses/${id}/default`, { method: 'POST' }));
}

/** Sends a confirmation link to the new address; nothing changes until it is opened. */
export function useChangeEmail() {
  return useMutation({
    mutationFn: (input: { newEmail: string; currentPassword: string }) =>
      api<undefined>('/account/email', { method: 'POST', body: input }),
  });
}

// --- privacy: download my data, delete my account (D113, D114) ---------------------------------

/** What stops the account being deleted now: staff accounts, open orders and open returns. */
export interface DeletionCheck {
  allowed: boolean;
  staff: boolean;
  orders: string[];
  returns: string[];
}

export function useDeletionCheck() {
  return useQuery({
    queryKey: ['account', 'deletion'],
    queryFn: ({ signal }) => api<DeletionCheck>('/account/deletion', { signal }),
  });
}

/** Downloads the JSON copy of the account's data; the password is asked again. */
export function useDataExport() {
  return useMutation({
    mutationFn: (password: string) =>
      apiDownload('/account/data-export', `block-and-sole-data-${new Date().toISOString().slice(0, 10)}.json`,
        { method: 'POST', body: { password }, accept: 'application/json' }),
  });
}

/** Deletes the account at once. The server signs out every device. */
export function useDeleteAccount() {
  return useMutation({
    mutationFn: (input: { password: string; confirm: string }) =>
      api<undefined>('/account/delete', { method: 'POST', body: input }),
  });
}

/**
 * Makes this tab a guest's once the account is gone. Returns `markDeleted`; the session is cleared when the
 * calling component unmounts. The home page loads lazily, so the account pages stay on screen a moment after
 * navigate(), and clearing it sooner would let their sign-in guard send the person to the sign-in page.
 */
export function useForgetAccountOnLeave() {
  const client = useQueryClient();
  const deleted = useRef(false);
  useEffect(() => () => {
    if (!deleted.current) return;
    client.setQueryData(sessionQuery.queryKey, { authenticated: false });
    client.removeQueries({ queryKey: ['account'] });
    void client.resetQueries({ queryKey: ['cart'] });
  }, [client]);
  return useCallback(() => {
    deleted.current = true;
  }, []);
}
