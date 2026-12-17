import { formatMoney } from '@/features/admin/products/options';
import type { Cell, Column, Dashboard } from './types';

/** Rounds up to 1, 2, 2.5 or 5 × a power of ten, so the axis reads in plain steps. */
export function niceCeil(value: number): number {
  if (value <= 0) return 0;
  const power = 10 ** Math.floor(Math.log10(value));
  const step = [1, 2, 2.5, 5, 10].find((s) => s * power >= value) ?? 10;
  return step * power;
}

export function formatBucket(start: string, bucket: Dashboard['chart']['bucket'], long = false): string {
  const date = new Date(`${start}T12:00:00Z`);
  const options: Intl.DateTimeFormatOptions = bucket === 'MONTH'
    ? { month: 'short', year: long ? 'numeric' : undefined, timeZone: 'UTC' }
    : { month: 'short', day: 'numeric', year: long ? 'numeric' : undefined, timeZone: 'UTC' };
  return new Intl.DateTimeFormat('en-CA', options).format(date);
}

/** Axis for bar values: a round step (about four of them), with zero always on the axis. */
export function axis(values: number[]): { min: number; max: number; ticks: number[] } {
  const high = Math.max(0, ...values);
  const low = Math.min(0, ...values);
  const step = niceCeil((high - low) / 4) || 25;
  const max = Math.max(step, Math.ceil(high / step) * step);
  const min = Math.floor(low / step) * step;
  const ticks: number[] = [];
  for (let v = min; v <= max + step / 2; v += step) ticks.push(Math.round(v * 100) / 100);
  return { min, max, ticks };
}

/** A report cell as text, by the column's kind. Empty cells show a dash. */
export function formatCell(value: Cell, column: Column): string {
  if (value === null || value === undefined || value === '') return '—';
  switch (column.kind) {
    case 'MONEY': return formatMoney(Number(value));
    case 'COUNT': return Number(value).toLocaleString('en-CA');
    case 'PERCENT': return `${Number(value).toLocaleString('en-CA', { maximumFractionDigits: 1 })}%`;
    case 'DECIMAL': return Number(value).toLocaleString('en-CA', { maximumFractionDigits: 2 });
    case 'DATE': return formatBucket(String(value), 'DAY', true);
    default: return String(value);
  }
}
