/** Date ranges for the dashboard and reports. Days are counted in the store's time zone (the server's setting). */
export type Preset = 'today' | '7d' | '30d' | '90d' | 'month' | 'year' | 'custom';
export const PRESETS: readonly Preset[] = ['today', '7d', '30d', '90d', 'month', 'year', 'custom'];
export const DEFAULT_ZONE = 'America/Toronto';
const ISO = /^\d{4}-\d{2}-\d{2}$/;

/** Today's date (YYYY-MM-DD) in the given time zone. */
export function todayIn(timeZone: string, now = new Date()): string {
  return new Intl.DateTimeFormat('en-CA', { timeZone, year: 'numeric', month: '2-digit', day: '2-digit' }).format(now);
}

export function addDays(date: string, days: number): string {
  const d = new Date(`${date}T00:00:00Z`);
  d.setUTCDate(d.getUTCDate() + days);
  return d.toISOString().slice(0, 10);
}

/** The dates a preset stands for; undefined for "custom". */
export function presetRange(preset: Preset, timeZone: string, now = new Date()): { from: string; to: string } | undefined {
  const today = todayIn(timeZone, now);
  switch (preset) {
    case 'today': return { from: today, to: today };
    case '7d': return { from: addDays(today, -6), to: today };
    case '30d': return { from: addDays(today, -29), to: today };
    case '90d': return { from: addDays(today, -89), to: today };
    case 'month': return { from: `${today.slice(0, 8)}01`, to: today };
    case 'year': return { from: `${today.slice(0, 5)}01-01`, to: today };
    default: return undefined;
  }
}

/** Which preset (if any) a range matches, so the menu shows it. */
export function presetOf(from: string, to: string, timeZone: string, now = new Date()): Preset {
  return PRESETS.find((p) => {
    const r = presetRange(p, timeZone, now);
    return r !== undefined && r.from === from && r.to === to;
  }) ?? 'custom';
}

export function validDate(value: string | null): string | undefined {
  return value && ISO.test(value) ? value : undefined;
}

/** Percent change from previous to value; undefined when there is nothing to compare with. */
export function change(value: number | undefined, previous: number | undefined): number | undefined {
  if (value === undefined || previous === undefined || previous === 0) return undefined;
  return ((value - previous) / Math.abs(previous)) * 100;
}
