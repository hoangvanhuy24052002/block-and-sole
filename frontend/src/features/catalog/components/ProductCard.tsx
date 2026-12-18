import { Link } from 'react-router';
import { useTranslation } from 'react-i18next';
import { Badge } from '@/components/ui/Badge';
import { cn } from '@/lib/cn';
import { CountdownText } from '@/features/releases/Countdown';
import type { ProductCard as Card } from '../types';
import { Price } from './Price';
import { ProductImage } from './ProductImage';

export const CARD_SIZES = '(min-width: 1024px) 23vw, (min-width: 768px) 31vw, 48vw';

/** Borderless card: image tile, name, colour count, price. The link opens the colour shown. */
export function ProductCard({ product, sizes = CARD_SIZES, priority = false, highlight }: {
  product: Card;
  sizes?: string;
  priority?: boolean;
  /** Words to mark in the name (search). Rendered as text nodes, so nothing is ever parsed as HTML. */
  highlight?: string;
}) {
  const { t } = useTranslation();
  const href = `/products/${product.slug}?colour=${encodeURIComponent(product.styleCode)}`;
  const badge = product.comingSoon
    ? { tone: 'dark' as const, label: t('catalog.comingSoon') }
    : product.soldOut
      ? { tone: 'neutral' as const, label: t('catalog.soldOut') }
      : product.discountPercent > 0
        ? { tone: 'sale' as const, label: t('catalog.sale') }
        : product.isNew
          ? { tone: 'accent' as const, label: t('catalog.new') }
          : null;

  return (
    <article className="group relative flex flex-col gap-3">
      <div className="relative aspect-square overflow-hidden bg-offwhite">
        <ProductImage
          image={product.image}
          sizes={sizes}
          priority={priority}
          className={cn('transition-opacity duration-300', product.hoverImage && 'group-hover:opacity-0')}
        />
        {product.hoverImage && (
          <ProductImage
            image={product.hoverImage}
            sizes={sizes}
            alt=""
            className="absolute inset-0 opacity-0 transition-opacity duration-300 group-hover:opacity-100"
          />
        )}
        {badge && <Badge tone={badge.tone} className="absolute top-3 left-3">{badge.label}</Badge>}
      </div>
      <div className="flex flex-col gap-0.5">
        <h3 className="text-sm font-semibold leading-snug">
          <Link to={href} className="after:absolute after:inset-0 focus-visible:outline-none focus-visible:after:outline-2 focus-visible:after:outline-offset-2 focus-visible:after:outline-ink">
            <Highlighted text={`${product.brand} ${product.name}`} query={highlight} />
          </Link>
        </h3>
        <p className="text-xs text-steel">
          {product.colourCount > 1 ? t('catalog.colours', { count: product.colourCount }) : product.colourway}
        </p>
        <Price price={product.price} regularPrice={product.regularPrice} discountPercent={product.discountPercent} />
        {product.comingSoon && product.releaseAt && (
          <p className="text-xs font-semibold">
            <CountdownText to={product.releaseAt} />
          </p>
        )}
      </div>
    </article>
  );
}

/** Marks query words inside text. React escapes every piece; no HTML strings are built. */
export function Highlighted({ text, query }: { text: string; query?: string | undefined }) {
  const words = (query ?? '').toLowerCase().split(/\s+/).filter((w) => w.length >= 2);
  if (words.length === 0) return <>{text}</>;
  const escaped = words.map((w) => w.replace(/[.*+?^${}()|[\]\\]/g, '\\$&'));
  const parts = text.split(new RegExp(`(${escaped.join('|')})`, 'gi'));
  return (
    <>
      {parts.map((part, i) =>
        words.includes(part.toLowerCase()) ? (
          <mark key={i} className="bg-curb-soft text-current">{part}</mark>
        ) : (
          <span key={i}>{part}</span>
        ),
      )}
    </>
  );
}
