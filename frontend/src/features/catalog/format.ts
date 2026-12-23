import { intlLocale } from '@/lib/locale';

const cad = new Intl.NumberFormat(intlLocale(), { style: 'currency', currency: 'CAD' });

export function formatPrice(amount: number) {
  return cad.format(amount);
}

/** A tax rate: "9.975%", or "9,975 %" in French. */
export function formatPercent(rate: number) {
  return new Intl.NumberFormat(intlLocale(), { style: 'percent', maximumFractionDigits: 3 }).format(rate);
}

/** A rating with one decimal: "4.5", or "4,5" in French. */
export function formatDecimal(value: number) {
  return new Intl.NumberFormat(intlLocale(), { minimumFractionDigits: 1, maximumFractionDigits: 1 }).format(value);
}

const releaseFormat = new Intl.DateTimeFormat(intlLocale(), { month: 'long', day: 'numeric', hour: 'numeric', minute: '2-digit' });

export function formatRelease(iso: string) {
  return releaseFormat.format(new Date(iso));
}
