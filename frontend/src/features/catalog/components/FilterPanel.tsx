import { Link } from 'react-router';
import { useTranslation } from 'react-i18next';
import { cn } from '@/lib/cn';
import { readMulti, type MultiKey } from '../filterParams';
import type { FacetValue, Facets } from '../types';
import { SWATCHES } from './swatches';

interface FilterPanelProps {
  facets: Facets;
  params: URLSearchParams;
  /** Keys fixed by the page itself (a brand page fixes `brand`); they are not offered as filters. */
  locked: string[];
  /** Where a category choice leads: category pages change path, search keeps the query. */
  categoryHref: (path: string) => string;
  onToggle: (key: MultiKey, value: string) => void;
  onSet: (key: string, value: string | null) => void;
}

/** Every filter group with counts. Groups with nothing to choose are left out. */
export function FilterPanel({ facets, params, locked, categoryHref, onToggle, onSet }: FilterPanelProps) {
  const { t } = useTranslation();
  const selected = (key: string) => readMulti(params, key);

  return (
    <div className="flex flex-col divide-y divide-line">
      {facets.categories.length > 0 && (
        <Group title={t('filters.category')} defaultOpen>
          <ul className="flex flex-col gap-1">
            {facets.categories.map((c) => (
              <li key={c.value}>
                <Link
                  to={categoryHref(c.value)}
                  className="flex justify-between rounded-control py-1.5 text-sm hover:underline"
                >
                  <span>{c.label}</span>
                  <span className="text-steel">{c.count}</span>
                </Link>
              </li>
            ))}
          </ul>
        </Group>
      )}

      {!locked.includes('gender') && facets.genders.length > 1 && (
        <CheckGroup title={t('filters.gender')} values={facets.genders} selected={selected('gender')} onToggle={(v) => onToggle('gender', v)} />
      )}

      {facets.sizes.map((system) => (
        <Group key={system.system} title={system.label} defaultOpen={selected('size').some((s) => s.startsWith(`${system.system}:`))}>
          <div className="grid grid-cols-4 gap-1.5 sm:grid-cols-5">
            {system.values.map((s) => {
              const on = selected('size').includes(s.value);
              return (
                <button
                  key={s.value}
                  type="button"
                  aria-pressed={on}
                  onClick={() => onToggle('size', s.value)}
                  className={cn(
                    'flex h-11 flex-col items-center justify-center rounded-control border text-sm',
                    on ? 'border-ink bg-curb font-semibold' : 'border-line bg-paper hover:border-ink',
                  )}
                >
                  {s.label}
                  <span className="sr-only">{t('filters.productCount', { count: s.count })}</span>
                </button>
              );
            })}
          </div>
        </Group>
      ))}

      {facets.widths.length > 0 && (
        <CheckGroup title={t('filters.width')} values={facets.widths} selected={selected('width')} onToggle={(v) => onToggle('width', v)} />
      )}

      {!locked.includes('brand') && facets.brands.length > 0 && (
        <CheckGroup title={t('filters.brand')} values={facets.brands} selected={selected('brand')} onToggle={(v) => onToggle('brand', v)} />
      )}

      {facets.colours.length > 0 && (
        <Group title={t('filters.colour')} defaultOpen={selected('colour').length > 0}>
          <ul className="grid grid-cols-2 gap-1">
            {facets.colours.map((c) => {
              const on = selected('colour').includes(c.value);
              return (
                <li key={c.value}>
                  <button
                    type="button"
                    aria-pressed={on}
                    onClick={() => onToggle('colour', c.value)}
                    className={cn('flex w-full items-center gap-2 rounded-control px-1 py-1.5 text-left text-sm', on && 'font-semibold')}
                  >
                    <span
                      aria-hidden="true"
                      className={cn('size-5 shrink-0 rounded-full ring-1 ring-line', on && 'ring-2 ring-ink ring-offset-2')}
                      style={{ background: SWATCHES[c.value] ?? '#ccc' }}
                    />
                    <span className="capitalize">{t(`colours.${c.value}`, { defaultValue: c.label })}</span>
                    <span className="ml-auto text-steel">{c.count}</span>
                  </button>
                </li>
              );
            })}
          </ul>
        </Group>
      )}

      {!locked.includes('price') && facets.prices.length > 0 && (
        <Group title={t('filters.price')} defaultOpen={params.has('price')}>
          <ul className="flex flex-col gap-1">
            {facets.prices.map((p) => {
              const on = params.get('price') === p.value;
              return (
                <li key={p.value}>
                  <button
                    type="button"
                    aria-pressed={on}
                    onClick={() => onSet('price', on ? null : p.value)}
                    className={cn('flex w-full justify-between rounded-control py-1.5 text-left text-sm', on && 'font-semibold underline')}
                  >
                    <span>{p.label}</span>
                    <span className="text-steel">{p.count}</span>
                  </button>
                </li>
              );
            })}
          </ul>
        </Group>
      )}

      {facets.materials.length > 0 && (
        <CheckGroup title={t('filters.material')} values={facets.materials} selected={selected('material')} onToggle={(v) => onToggle('material', v)} />
      )}
      {facets.activities.length > 0 && (
        <CheckGroup title={t('filters.activity')} values={facets.activities} selected={selected('activity')} onToggle={(v) => onToggle('activity', v)} />
      )}

      <Group title={t('filters.more')} defaultOpen={params.has('sale') || params.has('available')}>
        <div className="flex flex-col gap-2">
          {!locked.includes('sale') && (
            <Toggle
              label={t('filters.onSale')}
              count={facets.onSale}
              on={params.get('sale') === 'true'}
              onChange={(on) => onSet('sale', on ? 'true' : null)}
            />
          )}
          <Toggle
            label={t('filters.inStock')}
            count={facets.available}
            on={params.get('available') === 'true'}
            onChange={(on) => onSet('available', on ? 'true' : null)}
          />
        </div>
      </Group>
    </div>
  );
}

function Group({ title, children, defaultOpen = false }: { title: string; children: React.ReactNode; defaultOpen?: boolean }) {
  return (
    <details open={defaultOpen} className="group py-3">
      <summary className="flex cursor-pointer list-none items-center justify-between rounded-control py-1 text-sm font-semibold uppercase tracking-wide [&::-webkit-details-marker]:hidden">
        {title}
        <span aria-hidden="true" className="text-lg leading-none transition-transform group-open:rotate-45">+</span>
      </summary>
      <div className="pt-3">{children}</div>
    </details>
  );
}

function CheckGroup({ title, values, selected, onToggle }: {
  title: string;
  values: FacetValue[];
  selected: string[];
  onToggle: (value: string) => void;
}) {
  return (
    <Group title={title} defaultOpen={selected.length > 0}>
      <ul className="flex flex-col gap-0.5">
        {values.map((v) => {
          const on = selected.includes(v.value);
          return (
            <li key={v.value}>
              <label className="flex cursor-pointer items-center gap-3 rounded-control py-1.5 text-sm">
                <input type="checkbox" checked={on} onChange={() => onToggle(v.value)} className="size-4 accent-ink" />
                <span className={cn(on && 'font-semibold')}>{v.label}</span>
                <span className="ml-auto text-steel">{v.count}</span>
              </label>
            </li>
          );
        })}
      </ul>
    </Group>
  );
}

function Toggle({ label, count, on, onChange }: { label: string; count: number; on: boolean; onChange: (on: boolean) => void }) {
  return (
    <label className="flex cursor-pointer items-center gap-3 rounded-control py-1.5 text-sm">
      <input type="checkbox" role="switch" checked={on} onChange={(e) => onChange(e.target.checked)} className="size-4 accent-ink" />
      <span className={cn(on && 'font-semibold')}>{label}</span>
      <span className="ml-auto text-steel">{count}</span>
    </label>
  );
}
