import { cn } from '@/lib/cn';

export type ButtonVariant = 'primary' | 'secondary' | 'accent' | 'ghost' | 'danger' | 'inverse';
export type ButtonSize = 'sm' | 'md' | 'lg';

const VARIANTS: Record<ButtonVariant, string> = {
  primary: 'bg-ink text-paper hover:bg-charcoal',
  secondary: 'border border-ink text-ink bg-paper hover:bg-offwhite',
  accent: 'bg-curb text-ink hover:brightness-95',
  ghost: 'text-ink hover:bg-offwhite',
  danger: 'bg-brick text-paper hover:brightness-110',
  inverse: 'bg-paper text-ink hover:bg-offwhite',
};

/** Smallest heights: a long label may take two lines on a phone. */
const SIZES: Record<ButtonSize, string> = {
  sm: 'min-h-9 px-3 py-1 text-sm',
  md: 'min-h-11 px-5 py-1 text-sm',
  lg: 'min-h-14 px-8 py-1 text-base',
};

/** Button look for <button> and for links styled as buttons. */
export function buttonClasses(variant: ButtonVariant = 'primary', size: ButtonSize = 'md', fullWidth = false) {
  return cn(
    'inline-flex select-none items-center justify-center gap-2 rounded-control font-semibold tracking-wide transition-colors duration-150',
    'disabled:cursor-not-allowed disabled:opacity-45 aria-busy:cursor-progress',
    VARIANTS[variant],
    SIZES[size],
    fullWidth && 'w-full',
  );
}
