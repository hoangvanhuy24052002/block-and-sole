import type { ImageView } from '@/features/catalog/types';

/** Shapes of the wishlist API (backend: wishlist.WishlistApi). */
export type WishlistState = 'AVAILABLE' | 'SIZE_SOLD_OUT' | 'SOLD_OUT' | 'COMING_SOON' | 'UNAVAILABLE';

export interface WishlistItem {
  id: number;
  /** Absent when the product is no longer sold: no link and no price. */
  slug?: string;
  name: string;
  brand: string;
  colourway: string;
  styleCode: string;
  sku?: string;
  size?: string;
  price?: number;
  regularPrice?: number;
  discountPercent: number;
  currency?: string;
  state: WishlistState;
  image?: ImageView;
  addedAt: string;
}

export interface WishlistView {
  items: WishlistItem[];
  limit: number;
}
