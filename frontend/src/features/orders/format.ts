import type { BadgeTone } from '@/components/ui/Badge';
import type { OrderStatus } from './types';

export function formatDate(iso: string, withTime = false) {
  return new Intl.DateTimeFormat('en-CA', withTime
    ? { dateStyle: 'medium', timeStyle: 'short' }
    : { dateStyle: 'medium' }).format(new Date(iso));
}

export function statusTone(status: OrderStatus): BadgeTone {
  if (status === 'DELIVERED' || status === 'COLLECTED') return 'success';
  if (status === 'CANCELLED' || status === 'EXPIRED') return 'sale';
  if (status === 'SHIPPED' || status === 'OUT_FOR_DELIVERY' || status === 'READY_FOR_PICKUP') return 'accent';
  return 'neutral';
}
