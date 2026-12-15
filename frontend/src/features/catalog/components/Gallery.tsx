import { useRef, useState, type PointerEvent } from 'react';
import { useTranslation } from 'react-i18next';
import { ChevronLeft, ChevronRight, Maximize2 } from 'lucide-react';
import { Dialog } from '@/components/ui/Dialog';
import { cn } from '@/lib/cn';
import type { ImageView } from '../types';
import { ProductImage } from './ProductImage';

/** Product gallery: thumbnails, arrows, swipe, arrow keys, and a fullscreen zoom view. */
export function Gallery({ images, productName }: { images: ImageView[]; productName: string }) {
  const { t } = useTranslation();
  const [index, setIndex] = useState(0);
  const [zoom, setZoom] = useState(false);
  const swipeStart = useRef<number | null>(null);
  const count = images.length;

  const go = (delta: number) => setIndex((i) => (i + delta + count) % count);
  const current = images[Math.min(index, count - 1)];
  if (!current) return null;

  const onPointerDown = (e: PointerEvent) => {
    swipeStart.current = e.clientX;
  };
  const onPointerUp = (e: PointerEvent) => {
    if (swipeStart.current === null) return;
    const dx = e.clientX - swipeStart.current;
    swipeStart.current = null;
    if (Math.abs(dx) > 40 && count > 1) go(dx < 0 ? 1 : -1);
  };

  return (
    <section aria-roledescription="carousel" aria-label={t('product.gallery', { name: productName })} className="flex flex-col gap-3">
      <div
        className="relative aspect-square touch-pan-y select-none overflow-hidden bg-offwhite"
        onPointerDown={onPointerDown}
        onPointerUp={onPointerUp}
        onKeyDown={(e) => {
          if (e.key === 'ArrowRight') go(1);
          if (e.key === 'ArrowLeft') go(-1);
        }}
      >
        <div aria-live="polite" aria-atomic="true" className="size-full">
          <ProductImage image={current} sizes="(min-width: 1024px) 55vw, 100vw" priority={index === 0} className="pointer-events-none" />
          <span className="sr-only">{t('product.imageOf', { n: index + 1, count })}</span>
        </div>
        {count > 1 && (
          <>
            <button
              type="button"
              onClick={() => go(-1)}
              aria-label={t('product.previousImage')}
              className="absolute top-1/2 left-3 grid size-10 -translate-y-1/2 place-items-center rounded-full bg-paper/90 shadow-sm"
            >
              <ChevronLeft aria-hidden="true" className="size-5" />
            </button>
            <button
              type="button"
              onClick={() => go(1)}
              aria-label={t('product.nextImage')}
              className="absolute top-1/2 right-3 grid size-10 -translate-y-1/2 place-items-center rounded-full bg-paper/90 shadow-sm"
            >
              <ChevronRight aria-hidden="true" className="size-5" />
            </button>
          </>
        )}
        <button
          type="button"
          onClick={() => setZoom(true)}
          aria-label={t('product.zoom')}
          aria-haspopup="dialog"
          className="absolute right-3 bottom-3 grid size-10 place-items-center rounded-full bg-paper/90 shadow-sm"
        >
          <Maximize2 aria-hidden="true" className="size-4" />
        </button>
        {current.illustrative && (
          <p className="absolute bottom-3 left-3 rounded-control bg-paper/90 px-2 py-1 text-[11px] font-semibold text-steel">
            {t('product.illustrative')}
          </p>
        )}
      </div>

      {count > 1 && (
        <ul className="flex gap-2 overflow-x-auto pb-1" aria-label={t('product.thumbnails')}>
          {images.map((img, i) => (
            <li key={img.id} className="shrink-0">
              <button
                type="button"
                onClick={() => setIndex(i)}
                aria-label={t('product.showImage', { n: i + 1 })}
                aria-current={i === index ? 'true' : undefined}
                className={cn('block size-16 overflow-hidden bg-offwhite ring-1 md:size-20', i === index ? 'ring-2 ring-ink' : 'ring-line')}
              >
                <ProductImage image={img} sizes="80px" alt="" />
              </button>
            </li>
          ))}
        </ul>
      )}

      <Dialog open={zoom} onClose={() => setZoom(false)} title={productName}>
        <div className="flex flex-col gap-3">
          <div className="max-h-[75vh] overflow-auto bg-offwhite">
            <img src={current.url} width={current.width} height={current.height} alt={current.alt ?? ''} className="h-auto w-full" />
          </div>
          {count > 1 && (
            <div className="flex justify-between">
              <button type="button" onClick={() => go(-1)} className="inline-flex items-center gap-1 rounded-control p-2 text-sm font-semibold">
                <ChevronLeft aria-hidden="true" className="size-4" /> {t('product.previousImage')}
              </button>
              <span className="self-center text-sm text-steel">{t('product.imageOf', { n: index + 1, count })}</span>
              <button type="button" onClick={() => go(1)} className="inline-flex items-center gap-1 rounded-control p-2 text-sm font-semibold">
                {t('product.nextImage')} <ChevronRight aria-hidden="true" className="size-4" />
              </button>
            </div>
          )}
        </div>
      </Dialog>
    </section>
  );
}
