import { intlLocale } from '@/lib/locale';

const cad = new Intl.NumberFormat(intlLocale(), { style: 'currency', currency: 'CAD' });

export function formatPrice(amount: number) {
  return cad.format(amount);
}

const releaseFormat = new Intl.DateTimeFormat(intlLocale(), { month: 'long', day: 'numeric', hour: 'numeric', minute: '2-digit' });

export function formatRelease(iso: string) {
  return releaseFormat.format(new Date(iso));
}
