import { Link } from 'react-router';
import { useTranslation } from 'react-i18next';
import { ChevronRight } from 'lucide-react';
import { Badge } from '@/components/ui/Badge';
import { formatPrice } from '@/features/catalog/format';
import { formatDate } from '@/features/orders/format';
import { returnTone } from './format';
import type { ReturnSummary } from './types';

/** Returns as a list of rows; signed-in customers can open each one. */
export function ReturnList({ items, linked = true }: { items: ReturnSummary[]; linked?: boolean }) {
  const { t } = useTranslation();
  return (
    <ul className="flex flex-col divide-y divide-line border-y border-line">
      {items.map((r) => {
        const body = (
          <>
            <div className="flex min-w-0 flex-1 flex-col gap-1">
              <p className="font-semibold">{r.returnNumber}</p>
              <p className="truncate text-sm text-steel">
                {t(`returns.type.${r.type}`)} · {r.orderNumber} · {formatDate(r.createdAt)} · {t('returns.units', { count: r.units })}
              </p>
            </div>
            <div className="flex flex-col items-end gap-1">
              <Badge tone={returnTone(r.status)}>{t(`returns.status.${r.status}`)}</Badge>
              {r.refundAmount !== undefined && <span className="text-sm font-semibold">{formatPrice(r.refundAmount)}</span>}
            </div>
          </>
        );
        return (
          <li key={r.returnNumber}>
            {linked ? (
              <Link to={`/account/returns/${r.returnNumber}`}
                className="flex items-center gap-4 py-4 hover:bg-offwhite focus-visible:bg-offwhite sm:px-2">
                {body}
                <ChevronRight aria-hidden="true" className="size-5 shrink-0 text-steel" />
              </Link>
            ) : (
              <div className="flex items-center gap-4 py-4 sm:px-2">{body}</div>
            )}
          </li>
        );
      })}
    </ul>
  );
}
