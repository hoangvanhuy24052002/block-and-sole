import type { ReactNode } from 'react';
import { cn } from '@/lib/cn';

export type BadgeTone = 'neutral' | 'dark' | 'accent' | 'sale' | 'success';

const TONES: Record<BadgeTone, string> = {
  neutral: 'bg-offwhite text-ink',
  dark: 'bg-ink text-paper',
  accent: 'bg-curb text-ink',
  sale: 'bg-brick-soft text-brick',
  success: 'bg-moss-soft text-moss',
};

/** Badges always carry text, so meaning never depends on colour alone. */
export function Badge({ tone = 'neutral', children, className }: { tone?: BadgeTone; children: ReactNode; className?: string }) {
  return (
    <span
      className={cn(
        'inline-flex h-6 items-center rounded-control px-2 text-xs font-bold uppercase tracking-wider',
        TONES[tone],
        className,
      )}
    >
      {children}
    </span>
  );
}
