import { useTranslation } from 'react-i18next';
import type { SizeRow } from '../types';

/** Size conversion tables, one per size system, from `/size-chart`. */
export function SizeTables({ rows }: { rows: SizeRow[] }) {
  const { t } = useTranslation();
  const systems = ['US_M', 'US_W', 'US_Y', 'US_C'] as const;
  return (
    <div className="flex flex-col gap-8">
      {systems.map((s) => {
        const list = rows.filter((r) => r.system === s);
        if (list.length === 0) return null;
        return (
          <div key={s} className="overflow-x-auto" tabIndex={0} role="region" aria-label={t(`sizeGuide.systems.${s}`)}>
            <table className="w-full min-w-[28rem] text-left text-sm">
              <caption className="mb-2 text-left font-semibold">{t(`sizeGuide.systems.${s}`)}</caption>
              <thead>
                <tr className="border-b border-ink">
                  <th scope="col" className="py-2 pr-4">{t('sizeGuide.us')}</th>
                  {s === 'US_M' && <th scope="col" className="py-2 pr-4">{t('sizeGuide.usWomen')}</th>}
                  {s === 'US_W' && <th scope="col" className="py-2 pr-4">{t('sizeGuide.usMen')}</th>}
                  <th scope="col" className="py-2 pr-4">UK</th>
                  <th scope="col" className="py-2 pr-4">EU</th>
                  <th scope="col" className="py-2">{t('sizeGuide.cm')}</th>
                </tr>
              </thead>
              <tbody>
                {list.map((r) => (
                  <tr key={r.label} className="border-b border-line">
                    <th scope="row" className="py-1.5 pr-4 font-medium">{r.label}</th>
                    {s === 'US_M' && <td className="py-1.5 pr-4">{r.usWomen}</td>}
                    {s === 'US_W' && <td className="py-1.5 pr-4">{r.usMen}</td>}
                    <td className="py-1.5 pr-4">{r.uk}</td>
                    <td className="py-1.5 pr-4">{r.eu}</td>
                    <td className="py-1.5">{r.cm}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        );
      })}
      <p className="text-xs text-steel">{t('sizeGuide.note')}</p>
    </div>
  );
}
