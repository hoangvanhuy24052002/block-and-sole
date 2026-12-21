import { intlLocale } from '@/lib/locale';

/** 12500 -> "12,500". */
export function formatPoints(points: number): string {
  return new Intl.NumberFormat(intlLocale()).format(points);
}
