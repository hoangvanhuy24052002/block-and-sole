import { useId, useState } from 'react';
import { Link } from 'react-router';
import { useTranslation } from 'react-i18next';
import { Info, ShoppingBag, X } from 'lucide-react';
import { Badge } from '@/components/ui/Badge';
import { Button, IconButton } from '@/components/ui/Button';
import { buttonClasses } from '@/components/ui/buttonStyles';
import { Dialog } from '@/components/ui/Dialog';
import { SizeGrid } from '@/components/ui/SizeGrid';
import { EmptyState, ErrorState, Skeleton } from '@/components/ui/States';
import { toast } from '@/components/ui/toast-store';
import { cn } from '@/lib/cn';
import { usePageTitle } from '@/lib/usePageTitle';
import { ProductImage } from '@/features/catalog/components/ProductImage';
import { formatPrice } from '@/features/catalog/format';
import { useAvailability, useProduct } from '@/features/catalog/queries';
import { useCart, useDismissCartNotice, useRemoveLine, useUpdateLine } from '@/features/cart/queries';
import type { CartLine } from '@/features/cart/types';
import { bagErrorMessage } from '@/features/cart/errors';
import { BagSummary } from '@/features/cart/BagSummary';

/** The bag (spec section 9): change quantity, size or colour; save for later; totals from the server. */
export function BagPage() {
  const { t } = useTranslation();
  usePageTitle(t('bag.title'));
  const cart = useCart();
  const dismiss = useDismissCartNotice();

  return (
    <div className="mx-auto max-w-[90rem] px-4 py-10 sm:px-8 lg:py-14">
      <h1 className="font-wide text-3xl md:text-4xl">{t('bag.title')}</h1>
      {cart.isPending ? (
        <div aria-busy="true" className="mt-8 grid gap-8 lg:grid-cols-[1fr_22rem]">
          <div className="flex flex-col gap-4">{[0, 1].map((i) => <Skeleton key={i} className="h-40" />)}</div>
          <Skeleton className="h-56" />
        </div>
      ) : cart.isError ? (
        <ErrorState className="mt-8" title={t('errors.loadFailed')} body={bagErrorMessage(t, cart.error)} onRetry={() => void cart.refetch()} />
      ) : (
        <>
          <p className="mt-2 text-sm text-steel">{t('bag.itemCount', { count: cart.data.itemCount })}</p>
          {cart.data.notice === 'MERGE_CAPPED' && (
            <div role="status" className="mt-6 flex items-start gap-3 rounded-card border border-ink bg-curb/25 p-4 text-sm">
              <Info aria-hidden="true" className="mt-0.5 size-4 shrink-0" />
              <p className="flex-1">{t('bag.mergeCapped')}</p>
              <IconButton label={t('bag.dismiss')} className="-m-2" onClick={() => dismiss.mutate()}>
                <X aria-hidden="true" className="size-4" />
              </IconButton>
            </div>
          )}
          {cart.data.items.length === 0 ? (
            <EmptyState
              className="mt-8 rounded-card border border-line"
              icon={<ShoppingBag className="size-8" aria-hidden="true" />}
              title={t('bag.emptyTitle')}
              body={t('bag.emptyBody')}
              action={<Link to="/new-arrivals" className={buttonClasses('primary')}>{t('bag.browse')}</Link>}
            />
          ) : (
            <div className="mt-8 grid items-start gap-8 lg:grid-cols-[1fr_22rem] lg:gap-12">
              <ul className="flex flex-col border-t border-line" aria-label={t('bag.itemsLabel')}>
                {cart.data.items.map((line) => <BagLineRow key={line.id} line={line} />)}
              </ul>
              <aside aria-labelledby="bag-summary" className="flex flex-col gap-4 rounded-card bg-offwhite p-6 lg:sticky lg:top-32">
                <h2 id="bag-summary" className="text-xl">{t('bag.summary')}</h2>
                <BagSummary cart={cart.data} />
                {cart.data.readyForCheckout ? (
                  <Link to="/checkout" className={buttonClasses('primary', 'lg', true)}>{t('bag.checkout')}</Link>
                ) : (
                  <>
                    <Button size="lg" fullWidth disabled aria-describedby="bag-fix-lines">{t('bag.checkout')}</Button>
                    <p id="bag-fix-lines" className="text-sm font-semibold">{t('bag.fixLines')}</p>
                  </>
                )}
              </aside>
            </div>
          )}
          {cart.data.savedForLater.length > 0 && (
            <section aria-labelledby="saved-later" className="mt-14">
              <h2 id="saved-later" className="text-2xl">{t('bag.savedTitle', { count: cart.data.savedForLater.length })}</h2>
              <ul className="mt-4 flex flex-col border-t border-line">
                {cart.data.savedForLater.map((line) => <BagLineRow key={line.id} line={line} />)}
              </ul>
            </section>
          )}
        </>
      )}
    </div>
  );
}

function BagLineRow({ line }: { line: CartLine }) {
  const { t } = useTranslation();
  const update = useUpdateLine();
  const remove = useRemoveLine();
  const [editing, setEditing] = useState(false);
  const qtyId = useId();
  const href = line.slug ? `/products/${line.slug}?colour=${encodeURIComponent(line.styleCode)}` : null;
  const title = `${line.brand} ${line.name}`;
  const onError = (error: unknown) => toast.error(bagErrorMessage(t, error));
  const buyable = line.state !== 'UNAVAILABLE';
  const quantities = Array.from({ length: Math.max(line.maxQuantity, line.quantity) }, (_, i) => i + 1);

  return (
    <li className="flex gap-4 border-b border-line py-6 sm:gap-6">
      <div className="size-24 shrink-0 bg-offwhite sm:size-36">
        {line.image && <ProductImage image={line.image} sizes="(min-width: 640px) 144px, 96px" alt="" />}
      </div>
      <div className="flex min-w-0 flex-1 flex-col gap-1.5 text-sm">
        <div className="flex items-start justify-between gap-4">
          <div className="min-w-0">
            <p className="font-semibold text-steel">{line.brand}</p>
            <h3 className="text-base font-bold">
              {href ? <Link to={href} className="underline-offset-4 hover:underline">{line.name}</Link> : line.name}
            </h3>
            <p className="text-steel">{line.colourway} · {t('bag.size', { size: line.size })}</p>
          </div>
          {line.unitPrice !== undefined && (
            <div className="text-right">
              <p className={cn('font-semibold', line.unitPrice < (line.regularPrice ?? line.unitPrice) && 'text-brick')}>
                {formatPrice(line.lineTotal ?? line.unitPrice * line.quantity)}
              </p>
              {line.quantity > 1 && <p className="text-xs text-steel">{t('bag.each', { price: formatPrice(line.unitPrice) })}</p>}
            </div>
          )}
        </div>

        <LineMessages line={line} />

        <div className="mt-auto flex flex-wrap items-center gap-x-4 gap-y-2 pt-2">
          {!line.savedForLater && (
            <div className="flex items-center gap-2">
              <label htmlFor={qtyId} className="text-steel">
                {t('bag.qtyLabel')}{' '}<span className="sr-only">{t('bag.quantityFor', { name: title })}</span>
              </label>
              <select
                id={qtyId}
                value={line.quantity}
                disabled={!buyable || line.state === 'SOLD_OUT' || update.isPending}
                onChange={(e) => update.mutate({ id: line.id, quantity: Number(e.target.value) }, { onError })}
                className="rounded-control border border-line bg-paper px-2 py-1.5 font-semibold disabled:text-steel"
              >
                {quantities.map((n) => <option key={n} value={n}>{n}</option>)}
              </select>
            </div>
          )}
          {line.slug && (
            <Button variant="ghost" size="sm" onClick={() => setEditing(true)} aria-haspopup="dialog">
              {t('bag.edit')}{' '}<span className="sr-only">{t('bag.editLabel', { name: title })}</span>
            </Button>
          )}
          <Button variant="ghost" size="sm" loading={update.isPending && update.variables.savedForLater !== undefined}
            onClick={() => update.mutate({ id: line.id, savedForLater: !line.savedForLater }, {
              onSuccess: () => toast.info(line.savedForLater ? t('bag.movedToBag') : t('bag.savedForLater')),
              onError,
            })}>
            {line.savedForLater ? t('bag.moveToBag') : t('bag.saveForLater')}
          </Button>
          <Button variant="ghost" size="sm" loading={remove.isPending} aria-label={t('bag.removeLabel', { name: title })}
            onClick={() => remove.mutate(line.id, { onSuccess: () => toast.info(t('bag.removed')), onError })}>
            {t('bag.remove')}
          </Button>
        </div>
      </div>
      {editing && line.slug && <EditLineDialog line={line} slug={line.slug} onClose={() => setEditing(false)} />}
    </li>
  );
}

/** Explains anything that changed since the line was added: price, stock, or the product itself. */
function LineMessages({ line }: { line: CartLine }) {
  const { t } = useTranslation();
  const messages: { text: string; tone: 'info' | 'warn' }[] = [];
  if (line.state === 'UNAVAILABLE') messages.push({ text: t('bag.state.unavailable'), tone: 'warn' });
  if (line.state === 'SOLD_OUT') messages.push({ text: t('bag.state.soldOut'), tone: 'warn' });
  if (line.state === 'NOT_RELEASED') messages.push({ text: t('bag.state.notReleased'), tone: 'warn' });
  if (line.state === 'MEMBERS_ONLY') messages.push({ text: t('bag.state.membersOnly'), tone: 'warn' });
  if (line.state === 'OVER_LIMIT') messages.push({ text: t('bag.state.overLimit'), tone: 'warn' });
  if (line.state === 'DRAW_ONLY') messages.push({ text: t('bag.state.drawOnly'), tone: 'warn' });
  if (line.state === 'NOT_ENOUGH_STOCK') messages.push({ text: t('bag.state.notEnough', { count: line.maxQuantity }), tone: 'warn' });
  if (line.state === 'AVAILABLE' && line.remaining !== undefined) messages.push({ text: t('bag.onlyLeft', { count: line.remaining }), tone: 'info' });
  if (line.unitPrice !== undefined && line.unitPrice !== line.priceSeen) {
    const values = { from: formatPrice(line.priceSeen), to: formatPrice(line.unitPrice) };
    messages.push(line.unitPrice < line.priceSeen
      ? { text: t('bag.priceDropped', values), tone: 'info' }
      : { text: t('bag.priceRose', values), tone: 'warn' });
  }
  if (messages.length === 0) return null;
  return (
    <ul className="flex flex-col gap-1">
      {messages.map((m) => (
        <li key={m.text} className={cn('font-semibold', m.tone === 'warn' ? 'text-brick' : 'text-moss')}>
          {m.tone === 'warn' && <Badge tone="sale" className="mr-2 align-middle">{t('bag.attention')}</Badge>}
          {m.text}
        </li>
      ))}
    </ul>
  );
}

/** Change colour and size of a line, from the product's live colours, sizes and stock. */
function EditLineDialog({ line, slug, onClose }: { line: CartLine; slug: string; onClose: () => void }) {
  const { t } = useTranslation();
  const product = useProduct(slug);
  const availability = useAvailability(slug);
  const update = useUpdateLine();
  const [style, setStyle] = useState(line.styleCode);
  const [sku, setSku] = useState<string | null>(line.sku);
  const colours = product.data?.colourways ?? [];
  const colour = colours.find((c) => c.styleCode === style);
  const variants = (colour?.variants ?? []).filter((v) => v.width === line.width || !colour?.variants.some((x) => x.width === line.width));
  const stock = new Map((availability.data?.skus ?? []).map((s) => [s.sku, s]));
  const chosen = variants.some((v) => v.sku === sku) ? sku : null;

  return (
    <Dialog open onClose={onClose} title={t('bag.editTitle')} description={`${line.brand} ${line.name}`}
      footer={
        <>
          <Button variant="secondary" onClick={onClose}>{t('bag.cancel')}</Button>
          <Button disabled={!chosen || chosen === line.sku} loading={update.isPending}
            onClick={() => chosen && update.mutate({ id: line.id, sku: chosen }, {
              onSuccess: () => {
                toast.success(t('bag.updated'));
                onClose();
              },
              onError: (error) => toast.error(bagErrorMessage(t, error)),
            })}>
            {t('bag.saveChanges')}
          </Button>
        </>
      }>
      {product.isPending ? (
        <Skeleton className="h-48" />
      ) : product.isError ? (
        <p className="text-sm">{bagErrorMessage(t, product.error)}</p>
      ) : (
        <div className="flex flex-col gap-5">
          {colours.length > 1 && (
            <div>
              <p className="mb-2 text-sm font-semibold">{t('product.colour')}: {colour?.name}</p>
              <ul className="flex flex-wrap gap-2" aria-label={t('product.colours')}>
                {colours.map((c) => (
                  <li key={c.styleCode}>
                    <button type="button" aria-pressed={c.styleCode === style} aria-label={c.name}
                      onClick={() => { setStyle(c.styleCode); setSku(null); }}
                      className={cn('block size-14 overflow-hidden bg-offwhite ring-1', c.styleCode === style ? 'ring-2 ring-ink' : 'ring-line hover:ring-ink')}>
                      {c.images[0] && <ProductImage image={c.images[0]} sizes="56px" alt="" />}
                    </button>
                  </li>
                ))}
              </ul>
            </div>
          )}
          <SizeGrid
            legend={t('product.chooseSize')}
            options={variants.map((v) => ({ value: v.sku, label: v.size, available: stock.get(v.sku)?.state !== 'SOLD_OUT' }))}
            value={chosen}
            onChange={setSku}
            soldOutLabel={t('catalog.soldOut')}
            name={`edit-size-${line.id}`}
          />
        </div>
      )}
    </Dialog>
  );
}
