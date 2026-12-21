import { intlLocale } from '@/lib/locale';

/** "18:30" → "6:30 p.m." in Canadian English. The time is the store's own local time (no zone conversion). */
export function formatStoreTime(hhmm: string): string {
  const [h = 0, m = 0] = hhmm.split(':').map(Number);
  return new Date(2000, 0, 1, h, m).toLocaleTimeString(intlLocale(), { hour: 'numeric', minute: '2-digit' });
}

/** A store-local date "2026-12-26" for display, without moving it across time zones. */
export function formatStoreDate(isoDate: string): string {
  const [y = 2000, mo = 1, d = 1] = isoDate.split('-').map(Number);
  return new Date(y, mo - 1, d).toLocaleDateString(intlLocale(), { weekday: 'short', month: 'short', day: 'numeric' });
}

/** Short time-zone name for a store, such as "PT" or "ET", for a hint next to its hours. */
export function zoneLabel(timeZone: string): string {
  const part = new Intl.DateTimeFormat(intlLocale(), { timeZone, timeZoneName: 'short' })
    .formatToParts(new Date()).find((p) => p.type === 'timeZoneName');
  return part?.value ?? timeZone;
}
