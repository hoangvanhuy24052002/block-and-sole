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
}

export interface CheckoutRequest extends QuoteRequest {
  email: string;
  firstName: string;
  lastName: string;
  phone?: string;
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
  shipping: number;
  shippingDiscount: number;
  taxes: TaxLine[];
  tax: number;
  total: number;
  taxProvince: string;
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
  /** Absent when the order no longer waits for payment. */
  clientSecret?: string;
  publishableKey: string;
  total: number;
  currency: string;
  expiresAt: string;
  status: string;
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
  currency: string;
  createdAt: string;
  paidAt?: string;
  expiresAt: string;
}
