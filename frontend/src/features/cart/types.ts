import type { ImageView } from '@/features/catalog/types';

/** Shapes of the bag API (backend: cart.CartApi). Prices are worked out by the server. */
export type LineState = 'AVAILABLE' | 'NOT_ENOUGH_STOCK' | 'SOLD_OUT' | 'UNAVAILABLE';

export interface CartLine {
  id: number;
  sku: string;
  size: string;
  sizeSystem: string;
  width: string;
  /** Absent when the product is no longer sold: no link, price or image. */
  slug?: string;
  name: string;
  brand: string;
  colourway: string;
  styleCode: string;
  image?: ImageView;
  unitPrice?: number;
  regularPrice?: number;
  discountPercent: number;
  /** The unit price when the customer last changed this line. */
  priceSeen: number;
  lineTotal?: number;
  quantity: number;
  /** The most this line can be raised to now (stock and the per-size limit). */
  maxQuantity: number;
  /** Set only when few are left. */
  remaining?: number;
  state: LineState;
  savedForLater: boolean;
}

export interface CartView {
  items: CartLine[];
  savedForLater: CartLine[];
  itemCount: number;
  subtotal: number;
  savings: number;
  currency: string;
  readyForCheckout: boolean;
  notice?: 'MERGE_CAPPED';
  maxQuantity: number;
  maxLines: number;
}
