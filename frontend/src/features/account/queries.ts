import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { api } from '@/lib/api';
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
