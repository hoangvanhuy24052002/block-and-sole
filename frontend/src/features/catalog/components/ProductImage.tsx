import { useState } from 'react';
import { LogoMark } from '@/components/brand/Logo';
import { cn } from '@/lib/cn';
import type { ImageView } from '../types';

interface ProductImageProps {
  image: ImageView;
  /** The `sizes` attribute: how wide the image is shown at each breakpoint. */
  sizes: string;
  /** Load first (hero, main product image) instead of lazily. */
  priority?: boolean;
  /** Product shots are contained on a pale tile; lifestyle shots fill it. */
  fit?: 'contain' | 'cover';
  className?: string;
  alt?: string;
}

/**
 * Responsive product image with fixed dimensions (no layout shift). If a file fails to load at run
 * time, a neutral branded tile replaces it and the failure is logged. That tile is an error state,
 * never content.
 */
export function ProductImage({ image, sizes, priority = false, fit, className, alt }: ProductImageProps) {
  const [failed, setFailed] = useState(false);
  const objectFit = fit ?? (image.type === 'LIFESTYLE' ? 'cover' : 'contain');

  if (failed) {
    const description = alt ?? image.alt;
    return (
      <div
        {...(description ? { role: 'img', 'aria-label': description } : { 'aria-hidden': true })}
        className={cn('flex size-full items-center justify-center bg-offwhite', className)}
      >
        <LogoMark className="size-10 opacity-30" />
      </div>
    );
  }
  return (
    <img
      src={image.url}
      srcSet={image.srcSet}
      sizes={sizes}
      width={image.width}
      height={image.height}
      alt={alt ?? image.alt ?? ''}
      loading={priority ? 'eager' : 'lazy'}
      fetchPriority={priority ? 'high' : 'auto'}
      decoding="async"
      onError={() => {
        console.warn(`Image failed to load: ${image.url}`);
        setFailed(true);
      }}
      className={cn('size-full', objectFit === 'cover' ? 'object-cover' : 'object-contain', className)}
    />
  );
}
