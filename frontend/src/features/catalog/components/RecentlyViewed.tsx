import { useTranslation } from 'react-i18next';
import { useCardsBySlug } from '../queries';
import { useRecentlyViewed } from '../recentlyViewed';
import { ProductRail } from './ProductRail';

/** Rail of products this browser viewed recently (stored locally), newest first. Hidden when empty. */
export function RecentlyViewed({ exclude }: { exclude?: string }) {
  const { t } = useTranslation();
  const slugs = useRecentlyViewed().filter((s) => s !== exclude).slice(0, 8);
  const cards = useCardsBySlug(slugs);
  const ordered = slugs.map((s) => cards.data?.items.find((c) => c.slug === s)).filter((c) => c !== undefined);
  return <ProductRail id="recently-viewed" title={t('product.recentlyViewed')} products={ordered} />;
}
