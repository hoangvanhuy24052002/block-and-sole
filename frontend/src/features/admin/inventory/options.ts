import type { TFunction } from 'i18next';
import type { BadgeTone } from '@/components/ui/Badge';
import { ApiError } from '@/lib/api';
import { saveErrorMessage } from '../format';
import type { AdjustMode, AdjustReason, PoStatus, TransferStatus } from './types';

export const ADJUST_MODES: readonly AdjustMode[] = ['ADD', 'REMOVE', 'SET'];
export const ADJUST_REASONS: readonly AdjustReason[] = ['COUNT', 'DAMAGED', 'LOST', 'FOUND', 'OTHER'];
export const MOVEMENT_REASONS = [
  'OPENING_BALANCE', 'ADJUSTMENT', 'RECEIVED', 'RESERVED', 'RELEASED', 'EXPIRED', 'SOLD', 'TRANSFER_OUT',
  'TRANSFER_IN', 'RETURNED', 'CANCELLED',
] as const;
export const TRANSFER_STATUSES: readonly TransferStatus[] = ['DRAFT', 'IN_TRANSIT', 'RECEIVED', 'CANCELLED'];
export const PO_STATUSES: readonly PoStatus[] = ['DRAFT', 'SENT', 'PARTLY_RECEIVED', 'RECEIVED', 'CANCELLED'];
export const PROVINCES = ['AB', 'BC', 'MB', 'NB', 'NL', 'NS', 'NT', 'NU', 'ON', 'PE', 'QC', 'SK', 'YT'] as const;
export const LOCATION_CODE = /^[A-Z0-9]+(-[A-Z0-9]+)*$/;

const STATUS_TONES: Record<string, BadgeTone> = {
  DRAFT: 'neutral',
  IN_TRANSIT: 'accent',
  SENT: 'accent',
  PARTLY_RECEIVED: 'accent',
  RECEIVED: 'success',
  CANCELLED: 'dark',
};

export function statusTone(status: string): BadgeTone {
  return STATUS_TONES[status] ?? 'neutral';
}

/** On hand after an adjustment, or null when it would go below zero or below what checkouts hold. */
export function adjustedOnHand(onHand: number, reserved: number, mode: AdjustMode, quantity: number): number | null {
  const after = mode === 'ADD' ? onHand + quantity : mode === 'REMOVE' ? onHand - quantity : quantity;
  return after < reserved || after < 0 ? null : after;
}

/** Sum of quantity × unit cost over lines that have a cost; null when no line has one. */
export function costTotal(lines: ReadonlyArray<{ quantity: number; unitCost?: number | null }>): number | null {
  const priced = lines.filter((line) => line.unitCost !== undefined && line.unitCost !== null);
  if (priced.length === 0) return null;
  return Math.round(priced.reduce((sum, line) => sum + line.quantity * (line.unitCost ?? 0), 0) * 100) / 100;
}

/** "+4" / "−3" for stock movements. */
export function signed(change: number): string {
  if (change > 0) return `+${change}`;
  if (change < 0) return `−${Math.abs(change)}`;
  return '0';
}

/** A failed line action: the server names each line that went wrong; show them all. */
export function actionErrorMessage(t: TFunction, error: unknown): string {
  if (error instanceof ApiError && error.fieldErrors.length > 0) {
    return error.fieldErrors.map((f) => f.message).join(' ');
  }
  if (error instanceof ApiError && (error.code === 'CONFLICT' || error.code === 'IN_USE')) return error.message;
  return saveErrorMessage(t, error);
}
