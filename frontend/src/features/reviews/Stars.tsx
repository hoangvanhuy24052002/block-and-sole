import { Star } from 'lucide-react';
import { useTranslation } from 'react-i18next';
import { cn } from '@/lib/cn';

/** Read-only stars. The number is always given as text for screen readers. */
export function Stars({ value, size = 'sm', className }: { value: number; size?: 'sm' | 'lg'; className?: string }) {
  const { t } = useTranslation();
  const rounded = Math.round(value);
  return (
    <span className={cn('inline-flex items-center gap-0.5', className)} role="img" aria-label={t('reviews.starsLabel', { value })}>
      {[1, 2, 3, 4, 5].map((n) => (
        <Star key={n} aria-hidden="true"
          className={cn(size === 'lg' ? 'size-6' : 'size-4', n <= rounded ? 'fill-ink text-ink' : 'fill-none text-mist')} />
      ))}
    </span>
  );
}
