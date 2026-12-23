import { useEffect, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { cn } from '@/lib/cn';
import { timeLeft } from './format';

/**
 * Ticks toward a time, corrected by the server's clock ({@code skewMs} = server time minus this device's),
 * so a wrong phone clock never shows the wrong count.
 */
function useNow(skewMs: number, everyMs: number) {
  const [now, setNow] = useState(() => Date.now() + skewMs);
  useEffect(() => {
    const id = window.setInterval(() => setNow(Date.now() + skewMs), everyMs);
    return () => window.clearInterval(id);
  }, [skewMs, everyMs]);
  return now;
}

/**
 * The release countdown as four block-grid tiles (days, hours, minutes, seconds). The ticking numbers are
 * hidden from screen readers; the release date next to it carries the meaning. At zero it calls {@code onDone}, and
 * again after 2, 4, 8… seconds (at most 30) while it stays on the page: the server may open a moment later (I29).
 */
export function CountdownBlocks({ to, skewMs = 0, onDone, tone = 'light' }: {
  to: string;
  skewMs?: number;
  onDone?: () => void;
  tone?: 'light' | 'dark' | 'curb';
}) {
  const { t } = useTranslation();
  const now = useNow(skewMs, 1000);
  const left = timeLeft(to, now);
  const latest = useRef(onDone);
  useEffect(() => {
    latest.current = onDone;
  }, [onDone]);
  useEffect(() => {
    if (!left.done) return;
    let wait = 2000;
    let id: number;
    const check = () => {
      latest.current?.();
      id = window.setTimeout(check, wait);
      wait = Math.min(wait * 2, 30_000);
    };
    check();
    return () => window.clearTimeout(id);
  }, [left.done]);
  const units = [
    [left.days, t('releases.units.days')],
    [left.hours, t('releases.units.hours')],
    [left.minutes, t('releases.units.minutes')],
    [left.seconds, t('releases.units.seconds')],
  ] as const;
  return (
    <div aria-hidden="true" className="grid grid-cols-4 gap-1.5">
      {units.map(([value, label]) => (
        <div
          key={label}
          className={cn(
            'flex aspect-square flex-col items-center justify-center gap-0.5',
            tone === 'dark' && 'bg-ink text-paper',
            tone === 'light' && 'border border-ink bg-paper text-ink',
            tone === 'curb' && 'bg-ink text-curb',
          )}
        >
          <span className="font-wide text-2xl tabular-nums leading-none sm:text-3xl">{String(value).padStart(2, '0')}</span>
          <span className="text-[0.65rem] font-semibold uppercase tracking-[0.15em]">{label}</span>
        </div>
      ))}
    </div>
  );
}

/** A short "2d 4h 10m" for cards and lists; updates every minute. */
export function CountdownText({ to, className }: { to: string; className?: string }) {
  const { t } = useTranslation();
  const now = useNow(0, 60_000);
  const left = timeLeft(to, now);
  if (left.done) return null;
  return <span className={className}>{t('releases.countdownShort', { days: left.days, hours: left.hours, minutes: left.minutes })}</span>;
}
