import '@/i18n/admin';
import type { TFunction } from 'i18next';
import { errorMessage } from '@/features/auth/formErrors';
import { ApiError } from '@/lib/api';
import type { Snapshot } from './types';

/** Text for a failed save, with the stale-edit case spelled out. */
export function saveErrorMessage(t: TFunction, error: unknown): string {
  if (error instanceof ApiError && error.code === 'STALE_VERSION') return t('admin.errors.stale');
  return errorMessage(t, error);
}

/** "Air Max 90" → "air-max-90": the server accepts lower-case letters, digits and single hyphens. */
export function slugify(text: string): string {
  return text
    .normalize('NFKD')
    .replace(/[̀-ͯ]/g, '')
    .toLowerCase()
    .replace(/&/g, ' and ')
    .replace(/[^a-z0-9]+/g, '-')
    .replace(/^-+|-+$/g, '')
    .slice(0, 80)
    .replace(/-+$/g, '');
}

export function formatDateTime(iso: string): string {
  return new Intl.DateTimeFormat('en-CA', { dateStyle: 'medium', timeStyle: 'short', timeZone: 'America/Toronto' })
    .format(new Date(iso));
}

export const SLUG_PATTERN = /^[a-z0-9]+(-[a-z0-9]+)*$/;

/**
 * The fields that differ between two audit snapshots. A value is `undefined` when that side does not exist
 * (creations have no before, deletions no after).
 */
export function changedFields(before: Snapshot | undefined, after: Snapshot | undefined) {
  const keys = Array.from(new Set([...Object.keys(before ?? {}), ...Object.keys(after ?? {})]));
  return keys
    .filter((key) => !before || !after || JSON.stringify(before[key]) !== JSON.stringify(after[key]))
    .map((key) => ({ field: key, before: before ? (before[key] ?? null) : undefined, after: after ? (after[key] ?? null) : undefined }));
}
