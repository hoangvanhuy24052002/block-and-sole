import { useEffect, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Plus } from 'lucide-react';
import { Button } from '@/components/ui/Button';
import { TextField } from '@/components/ui/Field';
import { useSizeSearch } from './queries';
import type { StockRow } from './types';

/**
 * Finds sizes by product name, style code or SKU and adds one at a time to a transfer or purchase order.
 * Shows what is free at {@code locationId} so a transfer can be filled without leaving the page.
 */
export function SizePicker({ locationId, chosen, onAdd }: {
  locationId?: number;
  chosen: ReadonlyArray<number>;
  onAdd: (row: StockRow) => void;
}) {
  const { t } = useTranslation();
  const [text, setText] = useState('');
  const [q, setQ] = useState('');
  useEffect(() => {
    const timer = window.setTimeout(() => setQ(text.trim()), 300);
    return () => window.clearTimeout(timer);
  }, [text]);
  const results = useSizeSearch(q);
  const rows = q.length >= 2 ? (results.data?.items ?? []) : [];

  return (
    <div className="grid gap-3">
      <TextField label={t('admin.lines.find')} hint={t('admin.lines.findHint')} type="search" value={text}
        onChange={(e) => setText(e.target.value)} />
      {q.length >= 2 && !results.isPending && rows.length === 0 && (
        <p className="text-sm text-steel" role="status">{t('admin.lines.noMatch')}</p>
      )}
      {rows.length > 0 && (
        <ul className="grid max-h-72 gap-1 overflow-y-auto rounded-control border border-line p-1" aria-label={t('admin.lines.results')}>
          {rows.map((row) => {
            const here = locationId === undefined ? undefined
              : (row.levels.find((l) => l.locationId === locationId)?.available ?? 0);
            const added = chosen.includes(row.variantId);
            return (
              <li key={row.variantId} className="flex items-center justify-between gap-3 rounded-control px-2 py-2 hover:bg-offwhite">
                <div className="min-w-0 text-sm">
                  <p className="font-semibold">{row.productName}</p>
                  <p className="text-steel">
                    {row.colourName} · {row.sizeLabel} · <span className="font-mono">{row.sku}</span>
                    {here !== undefined && ` · ${t('admin.lines.availableHere', { count: here })}`}
                  </p>
                </div>
                <Button size="sm" variant="secondary" disabled={added} icon={<Plus className="size-4" aria-hidden="true" />}
                  aria-label={t('admin.lines.addNamed', { name: `${row.productName} ${row.colourName} ${row.sizeLabel}` })}
                  onClick={() => onAdd(row)}>
                  {added ? t('admin.lines.added') : t('admin.lines.add')}
                </Button>
              </li>
            );
          })}
        </ul>
      )}
    </div>
  );
}
