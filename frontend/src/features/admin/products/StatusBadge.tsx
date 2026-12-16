import { useTranslation } from 'react-i18next';
import { Badge, type BadgeTone } from '@/components/ui/Badge';
import type { ProductStatus } from '../types';

const TONES: Record<ProductStatus, BadgeTone> = {
  DRAFT: 'neutral',
  COMING_SOON: 'accent',
  ACTIVE: 'success',
  DISCONTINUED: 'dark',
  ARCHIVED: 'dark',
};

/** Product status as a labelled badge (never colour alone). */
export function StatusBadge({ status }: { status: ProductStatus }) {
  const { t } = useTranslation();
  return <Badge tone={TONES[status]}>{t(`admin.productStatus.${status}`)}</Badge>;
}
