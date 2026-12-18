import type { TFunction } from 'i18next';
import { ApiError } from '@/lib/api';
import { saveErrorMessage } from '../format';
import { parseAmount } from '../orders/options';
import type { AdminReturnItem, ItemCondition, ItemRefund } from './types';

export const CONDITIONS: readonly ItemCondition[] = ['SELLABLE', 'NOT_SELLABLE', 'REFUSED'];

/** The server's own words for rule breaks (wrong step, size sold out, amounts); generic text otherwise. */
export function returnErrorMessage(t: TFunction, error: unknown): string {
  if (error instanceof ApiError && error.fieldErrors.length > 0) {
    return error.fieldErrors.map((f) => f.message).join(' ');
  }
  if (error instanceof ApiError && ['ORDER_STATE', 'OUT_OF_STOCK', 'CONFLICT', 'VALIDATION_FAILED'].includes(error.code)) {
    return error.message;
  }
  return saveErrorMessage(t, error);
}

export interface RefundLine {
  amount: string;
  note: string;
}

export type RefundProblem = { id: number; kind: 'amount' | 'tooMuch' | 'note' };

/**
 * Checks what staff typed in the refund dialog the way the server will: an amount for every item, refused
 * items at 0, never more than was paid, and a note when less goes back.
 */
export function checkRefund(items: readonly AdminReturnItem[], lines: Record<number, RefundLine>):
  { refunds: ItemRefund[]; problems: RefundProblem[]; total: number } {
  const refunds: ItemRefund[] = [];
  const problems: RefundProblem[] = [];
  let cents = 0;
  for (const item of items) {
    if (item.condition === 'REFUSED') {
      refunds.push({ returnItemId: item.id, amount: 0 });
      continue;
    }
    const line = lines[item.id] ?? { amount: '', note: '' };
    const amount = parseAmount(line.amount);
    if (amount === null) {
      problems.push({ id: item.id, kind: 'amount' });
      continue;
    }
    if (amount > item.maxRefund) {
      problems.push({ id: item.id, kind: 'tooMuch' });
      continue;
    }
    cents += Math.round(amount * 100);
    const note = line.note.trim();
    if (amount < item.maxRefund && !note) {
      problems.push({ id: item.id, kind: 'note' });
      continue;
    }
    refunds.push({ returnItemId: item.id, amount, ...(note ? { note } : {}) });
  }
  return { refunds, problems, total: cents / 100 };
}
