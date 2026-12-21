import { intlLocale } from '@/lib/locale';

const dateTime = new Intl.DateTimeFormat(intlLocale(), {
  weekday: 'short', month: 'short', day: 'numeric', hour: 'numeric', minute: '2-digit', timeZoneName: 'short',
});
const time = new Intl.DateTimeFormat(intlLocale(), { hour: 'numeric', minute: '2-digit', timeZoneName: 'short' });
const month = new Intl.DateTimeFormat(intlLocale(), { month: 'long', year: 'numeric' });
const day = new Intl.DateTimeFormat(intlLocale(), { day: 'numeric' });
const weekday = new Intl.DateTimeFormat(intlLocale(), { weekday: 'short' });
const monthShort = new Intl.DateTimeFormat(intlLocale(), { month: 'short' });

/** "Sat, Dec 20, 10:00 a.m. EST" in the shopper's own time zone. */
export const formatReleaseTime = (iso: string) => dateTime.format(new Date(iso));
export const formatClock = (iso: string) => time.format(new Date(iso));
export const formatMonth = (iso: string) => month.format(new Date(iso));
export const dayParts = (iso: string) => {
  const d = new Date(iso);
  return { day: day.format(d), weekday: weekday.format(d), month: monthShort.format(d) };
};

/** Whole days, hours, minutes and seconds left until {@code to}, never below zero. */
export function timeLeft(to: string, now: number) {
  const ms = Math.max(0, new Date(to).getTime() - now);
  return {
    done: ms === 0,
    days: Math.floor(ms / 86_400_000),
    hours: Math.floor((ms % 86_400_000) / 3_600_000),
    minutes: Math.floor((ms % 3_600_000) / 60_000),
    seconds: Math.floor((ms % 60_000) / 1000),
  };
}
