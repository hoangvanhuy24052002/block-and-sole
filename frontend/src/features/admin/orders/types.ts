export type OrderStatus = 'AWAITING_PAYMENT' | 'CONFIRMED' | 'PROCESSING' | 'PACKED' | 'SHIPPED' | 'OUT_FOR_DELIVERY'
  | 'DELIVERED' | 'READY_FOR_PICKUP' | 'COLLECTED' | 'CANCELLED' | 'EXPIRED';
export type PaymentStatus = 'PENDING' | 'PAID' | 'FAILED' | 'PARTIALLY_REFUNDED' | 'REFUNDED';
export type DeliveryMethod = 'STANDARD' | 'EXPRESS' | 'PICKUP';
export type Carrier = 'CANADA_POST' | 'PUROLATOR' | 'UPS' | 'FEDEX' | 'DHL' | 'OTHER';
export type RefundReason = 'PRICE_ADJUSTMENT' | 'DAMAGED' | 'LATE_DELIVERY' | 'MISSING_ITEM' | 'GOODWILL' | 'OTHER' | 'CANCELLED'
  | 'RETURN' | 'ITEM_CANCELLED';

export interface OrderRow {
  orderNumber: string;
  status: OrderStatus;
  paymentStatus: PaymentStatus;
  deliveryMethod: DeliveryMethod;
  customerName: string;
  email: string;
  guest: boolean;
  itemCount: number;
  total: number;
  refundedTotal: number;
  pickupStore?: string;
  createdAt: string;
}

export interface OrderQueue {
  toPick: number;
  picking: number;
  toShip: number;
  readyForPickup: number;
  shipped: number;
}

export interface OrderItem {
  id: number;
  sku: string;
  productName: string;
  brandName: string;
  colourway: string;
  sizeLabel: string;
  quantity: number;
  shipped: number;
  /** Units cancelled one by one (refunded and put back in stock). */
  cancelledQuantity: number;
  unitPrice: number;
  discount: number;
  lineTotal: number;
}

export interface Shipment {
  id: number;
  carrier: Carrier;
  carrierName: string;
  trackingNumber: string;
  trackingUrl?: string;
  status: 'SHIPPED' | 'OUT_FOR_DELIVERY' | 'DELIVERED';
  shippedAt: string;
  deliveredAt?: string;
  createdBy?: string;
  items: { itemId: number; sku: string; productName: string; sizeLabel: string; quantity: number }[];
}

export interface Refund {
  id: number;
  amount: number;
  /** The part that went back to the gift card that paid for the order. */
  giftCardAmount: number;
  reason: RefundReason;
  note?: string;
  /** FAILED: the payment provider kept refusing it, and nothing sends it again by itself. */
  status: 'PENDING' | 'SUCCEEDED' | 'FAILED';
  createdAt: string;
  createdBy?: string;
}

export interface Note {
  id: number;
  body: string;
  author?: string;
  createdAt: string;
}

export interface OrderEvent {
  field: 'ORDER' | 'PAYMENT';
  fromStatus?: string;
  toStatus: string;
  note?: string;
  by?: string;
  at: string;
}

export interface OrderActions {
  start: boolean;
  pack: boolean;
  ship: boolean;
  shipmentStatus: boolean;
  ready: boolean;
  collect: boolean;
  cancel: boolean;
  cancelItems: boolean;
  refund: boolean;
  note: boolean;
}

export interface AdminOrder {
  orderNumber: string;
  status: OrderStatus;
  paymentStatus: PaymentStatus;
  deliveryMethod: DeliveryMethod;
  customer: { userId?: number; firstName: string; lastName: string; email: string; phone?: string };
  shippingAddress: string[];
  pickupStore?: { id: number; name: string; city: string };
  items: OrderItem[];
  subtotal: number;
  discount: number;
  couponCode?: string;
  promotionName?: string;
  promotionDiscount?: number;
  shipping: number;
  taxes: { type: string; rate: number; amount: number }[];
  tax: number;
  total: number;
  giftCardLast4?: string;
  giftCardAmount: number;
  /** Points spent on the order and what they took off. */
  rewardPoints: number;
  rewardDiscount: number;
  /** Points the order earned, after any refund; absent until delivered or collected. */
  pointsEarned?: number;
  refundedTotal: number;
  refundable: number;
  currency: string;
  createdAt: string;
  paidAt?: string;
  shipments: Shipment[];
  refunds: Refund[];
  notes: Note[];
  history: OrderEvent[];
  actions: OrderActions;
  /** Set on the free order that sends the new size of an exchange: the return it belongs to. */
  exchangeFor?: string;
  /** The exchange order waits until the returned pair arrives. */
  heldForReturn: boolean;
}

export interface LineQuantity {
  itemId: number;
  quantity: number;
}

export interface ShipInput {
  carrier: Carrier;
  trackingNumber: string;
  trackingUrl?: string;
  items: LineQuantity[];
}

export interface RefundInput {
  amount: number;
  /** The order's refundedTotal when the dialog opened: the server refuses the same refund sent twice (D143). */
  refundedSoFar: number;
  reason: RefundReason;
  note?: string;
  items?: LineQuantity[];
}

export interface OrderFilters {
  q: string;
  status: string;
  payment: string;
  delivery: string;
  from: string;
  to: string;
  page: number;
}
