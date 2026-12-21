import type { BadgeTone } from '@/components/ui/Badge';
import type { OrderDetail, OrderStatus } from './types';
import { intlLocale } from '@/lib/locale';

export function formatDate(iso: string, withTime = false) {
  return new Intl.DateTimeFormat(intlLocale(), withTime
    ? { dateStyle: 'medium', timeStyle: 'short' }
    : { dateStyle: 'medium' }).format(new Date(iso));
}

export function statusTone(status: OrderStatus): BadgeTone {
  if (status === 'DELIVERED' || status === 'COLLECTED') return 'success';
  if (status === 'CANCELLED' || status === 'EXPIRED') return 'sale';
  if (status === 'SHIPPED' || status === 'OUT_FOR_DELIVERY' || status === 'READY_FOR_PICKUP') return 'accent';
  return 'neutral';
}

/** Whether to offer Return or exchange; the server decides the rest (window, units left, gift cards). */
export function mayReturn(order: OrderDetail) {
  return (order.status === 'DELIVERED' || order.status === 'COLLECTED') && !order.exchangeFor
    && (order.paymentStatus === 'PAID' || order.paymentStatus === 'PARTIALLY_REFUNDED');
}
