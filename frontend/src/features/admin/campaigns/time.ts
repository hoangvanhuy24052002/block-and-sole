const STORE_ZONE = 'America/Toronto';

function offsetMinutes(date: Date, zone: string): number {
  const parts = new Intl.DateTimeFormat('en-US', {
    timeZone: zone, hourCycle: 'h23', year: 'numeric', month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit', second: '2-digit',
  }).formatToParts(date);
  const get = (type: string) => Number(parts.find((p) => p.type === type)?.value ?? 0);
  return (Date.UTC(get('year'), get('month') - 1, get('day'), get('hour'), get('minute'), get('second')) - date.getTime()) / 60_000;
}

/** An instant → "2027-03-01T09:30" in store time, for a datetime-local field. */
export function isoToStoreTime(iso: string | undefined | null, zone = STORE_ZONE): string {
  if (!iso) return '';
  const date = new Date(iso);
  return new Date(date.getTime() + offsetMinutes(date, zone) * 60_000).toISOString().slice(0, 16);
}

/** "2027-03-01T09:30" read as store time (D107) → an instant. */
export function storeTimeToIso(local: string, zone = STORE_ZONE): string | null {
  const m = /^(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2})$/.exec(local);
  if (!m) return null;
  const guess = Date.UTC(Number(m[1]), Number(m[2]) - 1, Number(m[3]), Number(m[4]), Number(m[5]));
  let ts = guess - offsetMinutes(new Date(guess), zone) * 60_000;
  const second = offsetMinutes(new Date(ts), zone);
  ts = guess - second * 60_000;
  return new Date(ts).toISOString();
}
