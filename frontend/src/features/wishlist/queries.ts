import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { api } from '@/lib/api';
import { useSession } from '@/features/auth/queries';
import { cartKey } from '@/features/cart/queries';
import type { WishlistView } from './types';

/** Under 'account' so it is dropped when someone else signs in. */
const wishlistKey = ['account', 'wishlist'] as const;

/** True when the signed-in user may keep a wishlist (customers; not staff-only accounts). */
export function useCanWish() {
  const session = useSession();
  return session.data?.user?.permissions.includes('wishlist.manage') ?? false;
}

export function useWishlist(enabled = true) {
  return useQuery({
    queryKey: wishlistKey,
    queryFn: ({ signal }) => api<WishlistView>('/wishlist', { signal }),
    enabled,
  });
}

export function useAddToWishlist() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (input: { styleCode: string; sku?: string | null }) =>
      api<WishlistView>('/wishlist/items', { method: 'POST', body: { styleCode: input.styleCode, sku: input.sku ?? null } }),
    onSuccess: (view) => client.setQueryData(wishlistKey, view),
  });
}

export function useRemoveFromWishlist() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (id: number) => api<undefined>(`/wishlist/items/${id}`, { method: 'DELETE' }),
    onSuccess: (_, id) =>
      client.setQueryData<WishlistView>(wishlistKey, (view) =>
        view ? { ...view, items: view.items.filter((i) => i.id !== id) } : view),
  });
}

/** Puts a saved size in the bag and takes it off the wishlist (one request, one transaction). */
export function useMoveToBag() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (id: number) => api<WishlistView>(`/wishlist/items/${id}/move-to-bag`, { method: 'POST' }),
    onSuccess: (view) => {
      client.setQueryData(wishlistKey, view);
      void client.invalidateQueries({ queryKey: cartKey });
    },
  });
}
