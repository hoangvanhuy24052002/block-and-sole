/** Order history, tracking and invoices (backend: order.OrderApi, shipping.ShipmentService). */
import type { OrderView as CheckoutOrderView } from '@/features/checkout/types';

export type OrderStatus = 'AWAITING_PAYMENT' | 'CONFIRMED' | 'PROCESSING' | 'PACKED' | 'SHIPPED' | 'OUT_FOR_DELIVERY'
  | 'DELIVERED' | 'READY_FOR_PICKUP' | 'COLLECTED' | 'CANCELLED' | 'EXPIRED';
export type PaymentStatus = OrderDetail['paymentStatus'];

export type HistoryEntry =
  | { field: 'ORDER'; status: OrderStatus; at: string; note?: string }
  | { field: 'PAYMENT'; status: PaymentStatus; at: string; note?: string };

export interface ShipmentLine {
  sku: string;
  name: string;
  size: string;
  quantity: number;
}

export interface Shipment {
  id: number;
  carrier: string;
  carrierName: string;
  trackingNumber: string;
  trackingUrl?: string;
  status: 'SHIPPED' | 'OUT_FOR_DELIVERY' | 'DELIVERED';
  shippedAt: string;
  deliveredAt?: string;
  items: ShipmentLine[];
}

export interface OrderDetail extends Omit<CheckoutOrderView, 'items' | 'status'> {
  status: OrderStatus;
  items: Array<CheckoutOrderView['items'][number] & { productSlug?: string; cancelledQuantity: number }>;
  cancelledAt?: string;
  cancellable: boolean;
  invoiceAvailable: boolean;
  history: HistoryEntry[];
  shipments: Shipment[];
  /** The return this free order replaces sizes for (an exchange); it ships once the return arrives. */
  exchangeFor?: string;
  heldForReturn: boolean;
}

export interface OrderSummary {
  orderNumber: string;
  status: OrderStatus;
  paymentStatus: PaymentStatus;
  createdAt: string;
  total: number;
  currency: string;
  itemCount: number;
  firstItem?: string;
}

export interface OrderPage {
  items: OrderSummary[];
  page: number;
  pageSize: number;
  total: number;
}

export interface TrackRequest {
  orderNumber: string;
  email: string;
}
