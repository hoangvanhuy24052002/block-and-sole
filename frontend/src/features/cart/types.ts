import type { ImageView } from '@/features/catalog/types';

/** Shapes of the bag API (backend: cart.CartApi). Prices are worked out by the server. */
export type LineState = 'AVAILABLE' | 'NOT_ENOUGH_STOCK' | 'SOLD_OUT' | 'UNAVAILABLE'
  | 'NOT_RELEASED' | 'MEMBERS_ONLY' | 'OVER_LIMIT' | 'DRAW_ONLY';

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
  /** The code on the bag; absent when there is none. */
  coupon?: CouponView;
  /** Everything taken off the items: the automatic promotion plus the code. */
  discount: number;
  /** The automatic promotion the bag gets, if any (its discount excludes free delivery). */
  promotion?: PromotionView;
  /** The code's part of {@link discount}. */
  couponDiscount: number;
  /** Standard delivery after the free threshold and any free-delivery code. */
  shipping: number;
  shippingDiscount: number;
  /** Still to spend for free standard delivery; 0 once reached. */
  freeShippingRemaining: number;
  /** Before tax, which needs a destination. */
  estimatedTotal: number;
  /** Block & Sole Rewards on the bag; absent for guests and staff. */
  reward?: RewardView;
}

export type RewardLevel = 'STARTER' | 'STREET' | 'GOLD' | 'ELITE';

/** Points on the bag (backend: cart.CartApi.RewardView). */
export interface RewardView {
  level: RewardLevel;
  balance: number;
  /** Points the customer asked to use. */
  requested: number;
  /** Points that apply now (whole steps, within the cap). */
  points: number;
  discount: number;
  /** The most points this bag can take. */
  maxPoints: number;
  stepPoints: number;
  stepValue: number;
  /** The level makes delivery free. */
  freeShipping: boolean;
}

export type CouponProblem =
  | 'NOT_ELIGIBLE' | 'MIN_SPEND' | 'NEEDS_MORE_ITEMS' | 'EXPIRED' | 'NOT_STARTED'
  | 'INACTIVE' | 'USED_UP' | 'SIGN_IN_REQUIRED' | 'LIMIT_REACHED' | 'BETTER_OFFER' | 'LEVEL_REQUIRED'
  | 'NOT_FIRST_ORDER';

export interface PromotionView {
  name: string;
  discount: number;
}

export interface CouponView {
  code: string;
  description: string;
  /** Set when the code gives nothing right now. */
  problem?: CouponProblem;
  /** Money still to spend (MIN_SPEND) or items to add (NEEDS_MORE_ITEMS). */
  amount?: number;
}

export interface TaxView {
  type: 'GST' | 'PST' | 'HST' | 'QST';
  /** A fraction: 0.13 is 13%. */
  rate: number;
  amount: number;
}

export interface EstimateView {
  province: string;
  delivery: 'STANDARD' | 'EXPRESS';
  subtotal: number;
  discount: number;
  shipping: number;
  shippingDiscount: number;
  taxes: TaxView[];
  tax: number;
  total: number;
  freeShippingRemaining: number;
  promotion?: PromotionView;
  couponDiscount: number;
  rewardDiscount: number;
  /** A rewards level made delivery free. */
  shippingPerk: boolean;
}
