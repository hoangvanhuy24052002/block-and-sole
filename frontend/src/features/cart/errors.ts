import type { TFunction } from 'i18next';
import { ApiError } from '@/lib/api';
import { errorMessage } from '@/features/auth/formErrors';

/** Bag errors in the storefront's own words; anything else falls back to the shared messages. */
export function bagErrorMessage(t: TFunction, error: unknown): string {
  if (error instanceof ApiError) {
    if (error.code === 'OUT_OF_STOCK') return t('bag.errors.outOfStock');
    if (error.code === 'LIMIT_REACHED') return error.message.includes('full') ? t('bag.errors.bagFull') : t('bag.errors.perSize');
    if (error.code === 'NOT_FOUND') return t('bag.errors.unavailable');
  }
  return errorMessage(t, error);
}
