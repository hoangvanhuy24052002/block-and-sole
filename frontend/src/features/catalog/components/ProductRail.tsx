import { Link } from 'react-router';
import type { ProductCard as Card } from '../types';
import { ProductCard } from './ProductCard';

/** A titled row of product cards; scrolls sideways on small screens. Hidden when empty. */
export function ProductRail({ id, title, products, viewAllHref, viewAllLabel, intro }: {
  id: string;
  title: string;
  products: Card[];
  viewAllHref?: string;
  viewAllLabel?: string;
  intro?: string;
}) {
  if (products.length === 0) return null;
  return (
    <section aria-labelledby={id} className="mx-auto max-w-[90rem] px-4 py-12 sm:px-8 md:py-16">
      <div className="mb-6 flex items-end justify-between gap-4">
        <div className="flex flex-col gap-1">
          <h2 id={id} className="text-2xl md:text-3xl">{title}</h2>
          {intro && <p className="text-sm text-steel">{intro}</p>}
        </div>
        {viewAllHref && viewAllLabel && (
          <Link to={viewAllHref} className="shrink-0 text-sm font-semibold underline underline-offset-4">
            {viewAllLabel}
          </Link>
        )}
      </div>
      <ul className="-mx-4 flex snap-x gap-4 overflow-x-auto px-4 pb-2 sm:mx-0 sm:px-0 md:grid md:grid-cols-4 md:overflow-visible">
        {products.slice(0, 8).map((p) => (
          <li key={p.slug} className="w-[46%] shrink-0 snap-start sm:w-[31%] md:w-auto">
            <ProductCard product={p} sizes="(min-width: 768px) 23vw, 46vw" />
          </li>
        ))}
      </ul>
    </section>
  );
}
