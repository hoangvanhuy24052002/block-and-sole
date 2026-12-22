import type { TFunction } from 'i18next';
import type { BadgeTone } from '@/components/ui/Badge';
import { ApiError } from '@/lib/api';
import { saveErrorMessage } from '../format';
import type { AdminOrder, Carrier, OrderItem, OrderStatus, PaymentStatus, RefundReason } from './types';

export const ORDER_STATUSES: readonly OrderStatus[] = ['AWAITING_PAYMENT', 'CONFIRMED', 'PROCESSING', 'PACKED', 'SHIPPED',
  'OUT_FOR_DELIVERY', 'DELIVERED', 'READY_FOR_PICKUP', 'COLLECTED', 'CANCELLED', 'EXPIRED'];
export const PAYMENT_STATUSES: readonly PaymentStatus[] = ['PENDING', 'PAID', 'FAILED', 'PARTIALLY_REFUNDED', 'REFUNDED'];
export const CARRIERS: readonly Carrier[] = ['CANADA_POST', 'PUROLATOR', 'UPS', 'FEDEX', 'DHL', 'OTHER'];
export const REFUND_REASONS: readonly RefundReason[] = ['PRICE_ADJUSTMENT', 'DAMAGED', 'LATE_DELIVERY', 'MISSING_ITEM',
  'GOODWILL', 'OTHER'];
/** Same rule as the server: 4 to 60 letters, digits or dashes. */
export const TRACKING_NUMBER = /^[A-Za-z0-9-]{4,60}$/;

const ORDER_TONES: Partial<Record<OrderStatus, BadgeTone>> = {
  CONFIRMED: 'accent',
  PROCESSING: 'accent',
  PACKED: 'accent',
  READY_FOR_PICKUP: 'accent',
  SHIPPED: 'neutral',
  OUT_FOR_DELIVERY: 'neutral',
  DELIVERED: 'success',
  COLLECTED: 'success',
  CANCELLED: 'dark',
};

const PAYMENT_TONES: Partial<Record<PaymentStatus, BadgeTone>> = {
  PAID: 'success',
  FAILED: 'sale',
  PARTIALLY_REFUNDED: 'sale',
  REFUNDED: 'dark',
};

export function orderTone(status: OrderStatus): BadgeTone {
  return ORDER_TONES[status] ?? 'neutral';
}

export function paymentTone(status: PaymentStatus): BadgeTone {
  return PAYMENT_TONES[status] ?? 'neutral';
}

/** Units still on the order: not cancelled. */
export function openUnits(item: Pick<OrderItem, 'quantity' | 'cancelledQuantity'>): number {
  return item.quantity - item.cancelledQuantity;
}

/** Units of each item not yet in a box. */
export function unitsLeft(items: readonly OrderItem[]): number {
  return items.reduce((sum, item) => sum + item.quantity - item.cancelledQuantity - item.shipped, 0);
}

/**
 * A suggested refund for whole units of some lines: what was paid for each unit (after discounts), plus the
 * same share of the tax. Rounded to cents and never above what is left to refund. Staff can change it.
 */
export function suggestedRefund(order: Pick<AdminOrder, 'items' | 'shipping' | 'tax' | 'refundable'>,
                                picked: Record<number, number>): number {
  let goods = 0;
  for (const item of order.items) {
    const units = Math.min(picked[item.id] ?? 0, openUnits(item));
    if (units > 0) goods += (item.lineTotal / item.quantity) * units;
  }
  const taxed = order.items.reduce((sum, item) => sum + item.lineTotal, 0) + order.shipping;
  const taxShare = taxed > 0 ? (order.tax * goods) / taxed : 0;
  return Math.min(Math.round((goods + taxShare) * 100) / 100, order.refundable);
}

/**
 * Parses a dollar amount typed by staff ("12", "12.5", "$1,012.50"); null when it isn't one, or has more than 2 decimals.
 * A comma only counts between thousands: "1,50" is refused, never read as 150.
 */
export function parseAmount(text: string): number | null {
  const clean = text.trim().replace(/^\$/, '');
  if (!/^(\d+|\d{1,3}(,\d{3})+)(\.\d{1,2})?$/.test(clean)) return null;
  return Number(clean.replace(/,/g, ''));
}

/** The server's own words when it refuses a step (already packed, not paid...), else the usual messages. */
export function orderErrorMessage(t: TFunction, error: unknown): string {
  if (error instanceof ApiError && error.fieldErrors.length > 0) {
    return error.fieldErrors.map((f) => f.message).join(' ');
  }
  if (error instanceof ApiError && ['ORDER_STATE', 'ORDER_NOT_CANCELLABLE', 'CONFLICT', 'STALE_VERSION'].includes(error.code)) {
    return error.message;
  }
  return saveErrorMessage(t, error);
}
