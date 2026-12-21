/** Shapes of the checkout and order API (backend: checkout.CheckoutApi, order.OrderApi). */
export type Delivery = 'STANDARD' | 'EXPRESS' | 'PICKUP';

export interface AddressInput {
  line1?: string;
  line2?: string;
  city?: string;
  province?: string;
  postalCode?: string;
}

export interface QuoteRequest {
  delivery: Delivery;
  address?: AddressInput;
  storeId?: number;
  /** A gift card code to pay part or all of the total (after tax). */
  giftCardCode?: string;
}

export interface CheckoutRequest extends QuoteRequest {
  email: string;
  firstName: string;
  lastName: string;
  phone?: string;
  /** The unticked "Email me news and offers" box (D101). */
  marketingOptIn?: boolean;
}

export interface TaxLine {
  type: string;
  /** A fraction: 0.13 is 13%. */
  rate: number;
  amount: number;
}

export interface QuoteView {
  subtotal: number;
  discount: number;
  couponCode?: string;
  promotionName?: string;
  promotionDiscount?: number;
  couponDiscount: number;
  rewardPoints: number;
  rewardDiscount: number;
  /** A rewards level made delivery free. */
  shippingPerk: boolean;
  shipping: number;
  shippingDiscount: number;
  taxes: TaxLine[];
  tax: number;
  total: number;
  taxProvince: string;
  giftCard?: GiftCardApplied;
  /** What is left to pay by card after the gift card. */
  amountDue: number;
}

export interface GiftCardApplied {
  last4: string;
  balance: number;
  applied: number;
}

export interface Store {
  id: number;
  name: string;
  city: string;
  province: string;
}

export interface OptionsView {
  paymentsAvailable: boolean;
  standardPrice: number;
  freeThreshold: number;
  expressPrice: number;
  stores: Store[];
}

export interface StartView {
  orderNumber: string;
  /** Absent when the order no longer waits for payment, or when a gift card paid it all (status CONFIRMED). */
  clientSecret?: string;
  publishableKey: string;
  total: number;
  currency: string;
  expiresAt: string;
  status: string;
  amountDue: number;
}

export interface OrderItem {
  sku: string;
  name: string;
  brand: string;
  colourway: string;
  size: string;
  quantity: number;
  unitPrice: number;
  discount: number;
  lineTotal: number;
}

export interface OrderView {
  orderNumber: string;
  status: string;
  paymentStatus: 'PENDING' | 'PAID' | 'FAILED' | 'PARTIALLY_REFUNDED' | 'REFUNDED';
  email: string;
  firstName: string;
  deliveryMethod: Delivery;
  address: string[];
  pickupStore?: string;
  items: OrderItem[];
  subtotal: number;
  discount: number;
  couponCode?: string;
  promotionName?: string;
  promotionDiscount?: number;
  shipping: number;
  taxes: TaxLine[];
  tax: number;
  total: number;
  giftCardLast4?: string;
  giftCardAmount: number;
  /** Points spent on the order and what they took off. */
  rewardPoints: number;
  rewardDiscount: number;
  /** Points the order earned, after any refund; absent until delivered or collected. */
  pointsEarned?: number;
  currency: string;
  createdAt: string;
  paidAt?: string;
  expiresAt: string;
}
