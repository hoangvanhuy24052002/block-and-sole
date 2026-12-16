import { useEffect, useRef, useState } from 'react';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router';
import { useTranslation } from 'react-i18next';
import { Archive, ArrowLeft, Check, Copy, ExternalLink, Trash2 } from 'lucide-react';
import { Button } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { Skeleton } from '@/components/ui/States';
import { toast } from '@/components/ui/toast-store';
import { LoadError, Panel } from '@/features/admin/components';
import { saveErrorMessage } from '@/features/admin/format';
import { BasicsStep } from '@/features/admin/products/BasicsStep';
import { ColoursStep } from '@/features/admin/products/ColoursStep';
import { DetailsStep } from '@/features/admin/products/DetailsStep';
import { ImagesStep } from '@/features/admin/products/ImagesStep';
import { EDITOR_STEPS, isLive } from '@/features/admin/products/options';
import { ReviewStep } from '@/features/admin/products/ReviewStep';
import { SizesStep } from '@/features/admin/products/SizesStep';
import { StatusBadge } from '@/features/admin/products/StatusBadge';
import { StockStep } from '@/features/admin/products/StockStep';
import { useAdminProduct, useDeleteProduct, useProductAction } from '@/features/admin/productQueries';
import type { AdminProduct, EditorStep } from '@/features/admin/types';
import { cn } from '@/lib/cn';

const CHECKED_STEPS: readonly EditorStep[] = ['basics', 'details', 'colours', 'images', 'sizes'];

/** The seven-step add-a-shoe flow; each step saves to the server, so a draft is never lost. */
export function ProductEditorPage() {
  const { t } = useTranslation();
  const { id } = useParams();
  const productId = id === undefined ? undefined : Number(id);
  const [params, setParams] = useSearchParams();
  const requested = params.get('step') as EditorStep | null;
  const step: EditorStep = productId === undefined ? 'basics' : requested && EDITOR_STEPS.includes(requested) ? requested : 'basics';
  const product = useAdminProduct(productId);
  const goTo = (next: EditorStep) => setParams({ step: next });
  const stepsNav = useRef<HTMLElement>(null);
  // On a phone the step bar scrolls sideways: keep the current step in sight.
  useEffect(() => {
    stepsNav.current?.querySelector('[aria-current="step"]')?.scrollIntoView?.({ block: 'nearest', inline: 'nearest' });
  }, [step, product.isPending]);

  if (productId !== undefined && product.isPending) {
    return <div aria-busy="true" className="grid gap-4"><Skeleton className="h-16 w-full" /><Skeleton className="h-96 w-full" /></div>;
  }
  if (productId !== undefined && product.isError) {
    return <LoadError error={product.error} onRetry={() => void product.refetch()} />;
  }
  const current = product.data;

  return (
    <div className="grid gap-6 [&>*]:min-w-0">
      <div className="grid gap-3">
        <Link to="/admin/products" className="inline-flex w-fit items-center gap-1.5 text-sm font-semibold text-steel hover:text-ink">
          <ArrowLeft className="size-4" aria-hidden="true" />
          {t('admin.products.back')}
        </Link>
        <div className="flex flex-wrap items-start justify-between gap-4">
          <div className="grid gap-2">
            <h1 className="font-display text-3xl uppercase leading-none tracking-tight sm:text-4xl">
              {current ? current.name : t('admin.products.add')}
            </h1>
            {current && <div className="flex flex-wrap items-center gap-2"><StatusBadge status={current.status} />
              <span className="text-sm text-steel">{current.brandName}</span></div>}
          </div>
          {current && <ProductActions product={current} />}
        </div>
      </div>

      <nav ref={stepsNav} aria-label={t('admin.editor.steps')}>
        <ol className="flex gap-1 overflow-x-auto pb-1">
          {EDITOR_STEPS.map((name, index) => {
            const blocked = current === undefined && name !== 'basics';
            // Ticks only for the steps the publish checklist covers; stock and review are never "missing".
            const done = current !== undefined && CHECKED_STEPS.includes(name) && !current.checklist.some((item) => item.step === name);
            const label = (
              <>
                <span className={cn('grid size-6 shrink-0 place-items-center rounded-full text-xs font-bold',
                  name === step ? 'bg-curb text-ink' : done ? 'bg-ink text-paper' : 'bg-offwhite text-steel')}>
                  {done && name !== step ? <Check className="size-3.5" aria-hidden="true" /> : index + 1}
                </span>
                <span>{t(`admin.editor.step.${name}`)}</span>
              </>
            );
            const classes = cn('flex min-h-11 items-center gap-2 whitespace-nowrap rounded-control px-3 text-sm font-semibold',
              name === step ? 'bg-ink text-paper' : 'text-ink hover:bg-offwhite');
            return (
              <li key={name}>
                {blocked ? (
                  <span className={cn(classes, 'cursor-not-allowed text-mist hover:bg-transparent')} aria-disabled="true">{label}</span>
                ) : (
                  <Link to={`?step=${name}`} replace className={classes} aria-current={name === step ? 'step' : undefined}>{label}</Link>
                )}
              </li>
            );
          })}
        </ol>
      </nav>

      <Panel className="p-4 sm:p-6">
        {step === 'basics' && <BasicsStep product={current} onNext={() => goTo('details')} />}
        {current && step === 'details' && <DetailsStep product={current} onNext={() => goTo('colours')} />}
        {current && step === 'colours' && <ColoursStep product={current} onNext={() => goTo('images')} />}
        {current && step === 'images' && <ImagesStep product={current} onNext={() => goTo('sizes')} />}
        {current && step === 'sizes' && <SizesStep product={current} onNext={() => goTo('stock')} />}
        {current && step === 'stock' && <StockStep product={current} onNext={() => goTo('review')} />}
        {current && step === 'review' && <ReviewStep product={current} onGoTo={goTo} />}
      </Panel>
    </div>
  );
}

function ProductActions({ product }: { product: AdminProduct }) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const action = useProductAction();
  const remove = useDeleteProduct();
  const [confirm, setConfirm] = useState<'archive' | 'delete' | null>(null);

  const duplicate = () =>
    action.mutate({ kind: 'duplicate', id: product.id }, {
      onSuccess: (copy) => {
        toast.success(t('admin.editor.duplicated', { name: copy.name }));
        void navigate(`/admin/products/${copy.id}?step=basics`);
      },
      onError: (error) => toast.error(saveErrorMessage(t, error)),
    });

  return (
    <div className="flex flex-wrap gap-2">
      {isLive(product.status) && (
        <a href={`/products/${product.slug}`} target="_blank" rel="noreferrer"
          className="inline-flex min-h-11 items-center gap-1.5 rounded-control px-3 text-sm font-semibold hover:bg-offwhite">
          <ExternalLink className="size-4" aria-hidden="true" />
          {t('admin.editor.viewInShop')}
          <span className="sr-only">{t('admin.opensNewTab')}</span>
        </a>
      )}
      <Button variant="secondary" size="sm" loading={action.isPending && action.variables.kind === 'duplicate'}
        icon={<Copy className="size-4" aria-hidden="true" />} onClick={duplicate}>
        {t('admin.editor.duplicate')}
      </Button>
      {product.status !== 'ARCHIVED' && (
        <Button variant="secondary" size="sm" icon={<Archive className="size-4" aria-hidden="true" />} onClick={() => setConfirm('archive')}>
          {t('admin.editor.archive')}
        </Button>
      )}
      {product.deletable && (
        <Button variant="danger" size="sm" icon={<Trash2 className="size-4" aria-hidden="true" />} onClick={() => setConfirm('delete')}>
          {t('admin.delete')}
        </Button>
      )}

      <Dialog
        open={confirm !== null}
        onClose={() => setConfirm(null)}
        title={confirm === 'delete' ? t('admin.editor.deleteTitle') : t('admin.editor.archiveTitle')}
        description={confirm === 'delete' ? t('admin.editor.deleteBody', { name: product.name })
          : t('admin.editor.archiveBody', { name: product.name })}
        footer={
          <div className="flex flex-wrap justify-end gap-3">
            <Button variant="ghost" onClick={() => setConfirm(null)}>{t('common.cancel')}</Button>
            {confirm === 'delete' ? (
              <Button variant="danger" loading={remove.isPending} onClick={() =>
                remove.mutate(product, {
                  onSuccess: () => {
                    toast.success(t('admin.editor.deleted', { name: product.name }));
                    void navigate('/admin/products');
                  },
                  onError: (error) => toast.error(saveErrorMessage(t, error)),
                })}>
                {t('admin.delete')}
              </Button>
            ) : (
              <Button loading={action.isPending} onClick={() =>
                action.mutate({ kind: 'status', id: product.id, status: 'ARCHIVED', version: product.version }, {
                  onSuccess: () => {
                    toast.success(t('admin.editor.archived', { name: product.name }));
                    setConfirm(null);
                  },
                  onError: (error) => toast.error(saveErrorMessage(t, error)),
                })}>
                {t('admin.editor.archive')}
              </Button>
            )}
          </div>
        }
      >
        <p className="text-sm text-steel">{confirm === 'delete' ? t('admin.cannotUndo') : t('admin.editor.archiveNote')}</p>
      </Dialog>
    </div>
  );
}
