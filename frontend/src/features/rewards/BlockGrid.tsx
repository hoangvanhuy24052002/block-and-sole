import { useTranslation } from 'react-i18next';
import { formatPrice } from '@/features/catalog/format';
import type { LevelView, RewardLevel } from './types';

const BLOCKS = 24;

/**
 * The block grid (spec signature element): spend over 12 months toward the top level, one block per
 * 1/24th of the top level's spend. Each level's starting block is marked with its name below.
 */
export function BlockGrid({ levels, spend, level }: { levels: LevelView[]; spend: number; level: RewardLevel }) {
  const { t } = useTranslation();
  const top = levels[levels.length - 1]?.spend ?? 0;
  if (top <= 0) return null;
  const filled = Math.min(BLOCKS, Math.floor((Math.min(spend, top) / top) * BLOCKS));
  const startOf = (l: LevelView) => Math.min(BLOCKS - 1, Math.round((l.spend / top) * BLOCKS));
  const current = levels.find((l) => l.code === level);
  return (
    <div className="flex flex-col gap-2">
      <div role="progressbar" aria-valuemin={0} aria-valuemax={top} aria-valuenow={Math.min(spend, top)}
        aria-valuetext={t('rewards.grid.value', { spend: formatPrice(spend), level: current?.name ?? '' })}
        aria-label={t('rewards.grid.label')}
        className="grid gap-1" style={{ gridTemplateColumns: `repeat(${BLOCKS}, minmax(0, 1fr))` }}>
        {Array.from({ length: BLOCKS }, (_, i) => {
          const starts = levels.some((l) => l.spend > 0 && startOf(l) === i);
          return (
            <span key={i} aria-hidden="true"
              className={`aspect-square rounded-[2px] ${i < filled ? 'bg-ink' : 'bg-line'} ${starts ? 'ring-1 ring-ink ring-offset-1' : ''}`} />
          );
        })}
      </div>
      <div className="relative h-10 text-xs text-steel" aria-hidden="true">
        {levels.map((l, index) => {
          const left = index === 0 ? 0 : (startOf(l) / BLOCKS) * 100;
          const last = index === levels.length - 1;
          return (
            <span key={l.code} className={`absolute top-0 flex flex-col ${last ? 'right-0 items-end text-right' : ''} ${l.code === level ? 'font-semibold text-ink' : ''}`}
              style={last ? undefined : { left: `${left}%` }}>
              <span className="hidden sm:inline">{l.name}</span>
              <span className="sm:hidden">{t(`rewards.levelShort.${l.code}`)}</span>
              <span>{formatPrice(l.spend)}</span>
            </span>
          );
        })}
      </div>
    </div>
  );
}
