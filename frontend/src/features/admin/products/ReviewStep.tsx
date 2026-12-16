import { useState } from 'react';
import { Link } from 'react-router';
import { useTranslation } from 'react-i18next';
import { CircleAlert, CircleCheck, ImageOff } from 'lucide-react';
import { Button } from '@/components/ui/Button';
import { toast } from '@/components/ui/toast-store';
import { ApiError } from '@/lib/api';
import { FormAlert } from '../components';
import { saveErrorMessage } from '../format';
import { useProductAction } from '../productQueries';
import type { AdminProduct, EditorStep, ProductStatus } from '../types';
import { StepHeading } from './BasicsStep';
import { formatMoney, isLive } from './options';

/** Which status changes to offer from each status. */
const NEXT: Record<ProductStatus, ProductStatus[]> = {
  DRAFT: ['ACTIVE', 'COMING_SOON'],
  COMING_SOON: ['ACTIVE', 'DRAFT'],
  ACTIVE: ['DRAFT', 'DISCONTINUED'],
  DISCONTINUED: ['ACTIVE', 'DRAFT'],
  ARCHIVED: ['DRAFT'],
};

/** Step 7: what shoppers will see, what is still missing, and publishing (the server checks the same list). */
export function ReviewStep({ product, onGoTo }: { product: AdminProduct; onGoTo: (step: EditorStep) => void }) {
  const { t } = useTranslation();
  const action = useProductAction();
  const [error, setError] = useState<string | null>(null);
  const ready = product.checklist.length === 0;
  const comingSoonReady = ready && product.releaseAt !== undefined && new Date(product.releaseAt) > new Date();

  const change = (status: ProductStatus) => {
    setError(null);
    action.mutate({ kind: 'status', id: product.id, status, version: product.version }, {
      onSuccess: () => toast.success(t(`admin.review.done.${status}`, { name: product.name })),
      onError: (e) => setError(e instanceof ApiError && e.code === 'PUBLISH_BLOCKED' ? t('admin.review.blocked') : saveErrorMessage(t, e)),
    });
  };

  return (
    <div className="grid gap-6">
      <StepHeading title={t('admin.editor.step.review')} body={t('admin.review.intro')} />
      <FormAlert message={error} />

      <section aria-labelledby="checklist-title" className="grid gap-3">
        <h3 id="checklist-title" className="font-semibold">{t('admin.review.checklist')}</h3>
        {ready ? (
          <p className="flex items-center gap-2 rounded-control bg-moss-soft p-3 text-sm" role="status">
            <CircleCheck className="size-5 shrink-0 text-moss" aria-hidden="true" />
            {t('admin.review.ready')}
          </p>
        ) : (
          <ul className="grid gap-2">
            {product.checklist.map((item) => (
              <li key={`${item.key}-${item.colourwayId ?? ''}`} className="flex flex-wrap items-center justify-between gap-2 rounded-control border border-line p-3">
                <span className="flex items-start gap-2 text-sm">
                  <CircleAlert className="mt-0.5 size-4 shrink-0 text-brick" aria-hidden="true" />
                  {item.message}
                </span>
                <Button size="sm" variant="secondary" onClick={() => onGoTo(item.step)}>
                  {t('admin.review.fix', { step: t(`admin.editor.step.${item.step}`) })}
                </Button>
              </li>
            ))}
          </ul>
        )}
      </section>

      <section aria-labelledby="preview-title" className="grid gap-3">
        <h3 id="preview-title" className="font-semibold">{t('admin.review.preview')}</h3>
        <ul className="grid gap-4 sm:grid-cols-2 lg:grid-cols-3">
          {product.colourways.filter((c) => c.active).map((colour) => {
            const primary = colour.images.find((image) => image.primary && image.status === 'READY');
            return (
              <li key={colour.id} className="grid gap-2">
                <div className="grid aspect-square place-items-center overflow-hidden rounded-card bg-offwhite">
                  {primary ? (
                    <img src={primary.url} alt={primary.altText ?? ''} className="size-full object-contain" />
                  ) : (
                    <ImageOff className="size-8 text-steel" aria-label={t('admin.images.needsPrimary')} />
                  )}
                </div>
                <p className="text-sm text-steel">{product.brandName}</p>
                <p className="font-semibold">{product.name}</p>
                <p className="text-sm">{colour.name}</p>
                <p className="font-semibold">
                  {colour.salePrice !== undefined ? (
                    <><span className="text-brick">{formatMoney(colour.salePrice)}</span>{' '}
                      <s className="font-normal text-steel">{formatMoney(colour.regularPrice)}</s></>
                  ) : formatMoney(colour.regularPrice)}
                </p>
                <p className="text-sm text-steel">
                  {t('admin.review.sizes', { count: colour.variants.filter((v) => v.active).length })}
                </p>
              </li>
            );
          })}
        </ul>
      </section>

      <section aria-labelledby="status-title" className="grid gap-3">
        <h3 id="status-title" className="font-semibold">{t('admin.review.status')}</h3>
        <p className="text-sm text-steel">{t(`admin.review.now.${product.status}`)}</p>
        <div className="flex flex-wrap gap-3">
          {NEXT[product.status].map((status) => {
            const blocked = status === 'ACTIVE' ? !ready : status === 'COMING_SOON' ? !comingSoonReady : false;
            return (
              <Button key={status} variant={status === 'ACTIVE' ? 'primary' : 'secondary'} disabled={blocked}
                loading={action.isPending && action.variables.kind === 'status' && action.variables.status === status}
                onClick={() => change(status)}>
                {t(`admin.review.to.${status}`)}
              </Button>
            );
          })}
        </div>
        {!ready && <p className="text-sm text-steel">{t('admin.review.fixFirst')}</p>}
        {ready && NEXT[product.status].includes('COMING_SOON') && !comingSoonReady && (
          <p className="text-sm text-steel">{t('admin.review.comingSoonNeedsDate')}</p>
        )}
        {isLive(product.status) && (
          <Link to={`/products/${product.slug}`} className="w-fit text-sm font-semibold underline">{t('admin.editor.viewInShop')}</Link>
        )}
      </section>
    </div>
  );
}
