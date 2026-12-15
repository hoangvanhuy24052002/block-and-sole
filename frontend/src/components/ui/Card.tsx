import type { HTMLAttributes } from 'react';
import { cn } from '@/lib/cn';

/**
 * Thin border, no heavy shadow (spec: "thin borders over heavy shadows").
 * Pass a `bg-*` class to tint it; the default paper background is then left out, because two
 * Tailwind background utilities on one element resolve by stylesheet order, not class order.
 */
export function Card({ className, ...rest }: HTMLAttributes<HTMLDivElement>) {
  const hasBackground = /(^|\s)bg-/.test(className ?? '');
  return <div className={cn('rounded-card border border-line p-6', !hasBackground && 'bg-paper', className)} {...rest} />;
}
