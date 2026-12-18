import type { BadgeTone } from '@/components/ui/Badge';
import type { NewReturn, OptionItem, ReturnStatus, ReturnType } from './types';

export function returnTone(status: ReturnStatus): BadgeTone {
  if (status === 'COMPLETED') return 'success';
  if (status === 'REJECTED') return 'sale';
  if (status === 'APPROVED' || status === 'RECEIVED') return 'accent';
  return 'neutral';
}

/** What the customer picked for one order line: how many units and, for an exchange, which size. */
export interface Pick {
  quantity: number;
  exchangeSku: string;
}

/** Lines the customer can pick for this kind of request (an exchange needs another size in stock). */
export function pickable(item: OptionItem, type: ReturnType) {
  if (item.returnable < 1) return false;
  return type === 'RETURN' || item.exchangeSizes.some((s) => s.available);
}

/** The refund estimate shown before sending: what was paid for the chosen units (staff confirm it later). */
export function estimate(items: OptionItem[], picks: Record<number, Pick>) {
  const cents = items.reduce((sum, item) => {
    const pick = picks[item.orderItemId];
    return pick ? sum + Math.round(item.paidPerUnit * 100) * pick.quantity : sum;
  }, 0);
  return cents / 100;
}

export type PickProblem = 'noItems' | 'noSize' | null;

export function checkPicks(items: OptionItem[], picks: Record<number, Pick>, type: ReturnType): PickProblem {
  const chosen = items.filter((i) => picks[i.orderItemId] && pickable(i, type));
  if (chosen.length === 0) return 'noItems';
  if (type === 'EXCHANGE' && chosen.some((i) => !picks[i.orderItemId]?.exchangeSku)) return 'noSize';
  return null;
}

export function toRequest(items: OptionItem[], picks: Record<number, Pick>, form: Omit<NewReturn, 'items'>): NewReturn {
  const lines = items.filter((i) => picks[i.orderItemId] && pickable(i, form.type)).map((i) => {
    const pick = picks[i.orderItemId] ?? { quantity: 1, exchangeSku: '' };
    return form.type === 'EXCHANGE'
      ? { orderItemId: i.orderItemId, quantity: pick.quantity, exchangeSku: pick.exchangeSku }
      : { orderItemId: i.orderItemId, quantity: pick.quantity };
  });
  const comment = form.comment?.trim();
  return { type: form.type, method: form.method, reason: form.reason, ...(comment ? { comment } : {}), items: lines };
}
