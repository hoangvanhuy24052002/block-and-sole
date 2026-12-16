import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Button } from '@/components/ui/Button';
import type { AdminProduct } from '../types';
import { StepHeading } from './BasicsStep';
import { ImageManager } from './ImageManager';
import { cn } from '@/lib/cn';

/** Step 4: photos for each colour. */
export function ImagesStep({ product, onNext }: { product: AdminProduct; onNext: () => void }) {
  const { t } = useTranslation();
  const [selected, setSelected] = useState<number | undefined>(product.colourways[0]?.id);
  const colour = product.colourways.find((c) => c.id === selected) ?? product.colourways[0];

  return (
    <div className="grid gap-5">
      <StepHeading title={t('admin.editor.step.images')} body={t('admin.images.intro')} />
      {colour === undefined ? (
        <p className="text-sm">{t('admin.editor.needColourFirst')}</p>
      ) : (
        <>
          {product.colourways.length > 1 && (
            <div role="group" aria-label={t('admin.editor.chooseColour')} className="flex flex-wrap gap-2">
              {product.colourways.map((c) => {
                const missing = !c.images.some((image) => image.primary && image.status === 'READY' && image.altText);
                return (
                  <button key={c.id} type="button" aria-pressed={c.id === colour.id} onClick={() => setSelected(c.id)}
                    className={cn('min-h-11 rounded-control border px-3 text-sm font-semibold',
                      c.id === colour.id ? 'border-ink bg-ink text-paper' : 'border-line hover:border-ink')}>
                    {c.name}
                    <span className="ml-1 font-normal">({c.images.length})</span>
                    {missing && <span className="sr-only"> {t('admin.images.needsPrimary')}</span>}
                    {missing && <span aria-hidden="true" className="ml-1 text-brick">•</span>}
                  </button>
                );
              })}
            </div>
          )}
          <ImageManager key={colour.id} product={product} colour={colour} />
        </>
      )}
      <div><Button onClick={onNext}>{t('admin.editor.continue')}</Button></div>
    </div>
  );
}
