import { useLayoutEffect, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { formatPrice } from '@/features/catalog/format';
import { axis, formatBucket } from './format';
import type { ChartPoint, Dashboard } from './types';

const HEIGHT = 240;
const M = { top: 12, right: 8, bottom: 28, left: 64 };

function compactMoney(value: number): string {
  const abs = Math.abs(value);
  const text = abs >= 1000 ? `$${Number((abs / 1000).toFixed(abs >= 10000 ? 0 : 1))}k` : `$${Math.round(abs)}`;
  return value < 0 ? `−${text}` : text;
}

/** A bar whose data end (top for gains, bottom for losses) has 4px rounded corners; the baseline end is square. */
function barPath(x: number, w: number, y0: number, y1: number): string {
  const up = y1 < y0;
  const h = Math.abs(y1 - y0);
  const r = Math.min(4, w / 2, h);
  if (h < 0.5) return '';
  if (up) {
    return `M${x},${y0} V${y1 + r} Q${x},${y1} ${x + r},${y1} H${x + w - r} Q${x + w},${y1} ${x + w},${y1 + r} V${y0} Z`;
  }
  return `M${x},${y0} V${y1 - r} Q${x},${y1} ${x + r},${y1} H${x + w - r} Q${x + w},${y1} ${x + w},${y1 - r} V${y0} Z`;
}

function useWidth() {
  const ref = useRef<HTMLDivElement>(null);
  const [width, setWidth] = useState(0);
  useLayoutEffect(() => {
    const el = ref.current;
    if (!el) return;
    if (typeof ResizeObserver === 'undefined') {
      setWidth(el.clientWidth);
      return;
    }
    const observer = new ResizeObserver((entries) => setWidth(Math.floor(entries[0]?.contentRect.width ?? 0)));
    observer.observe(el);
    return () => observer.disconnect();
  }, []);
  return { ref, width };
}

/** Net sales per day, week or month as plain SVG bars, with a hover tooltip and a table for screen readers. */
export function SalesChart({ chart }: { chart: Dashboard['chart'] }) {
  const { t } = useTranslation();
  const { ref, width } = useWidth();
  const [hover, setHover] = useState<number | null>(null);
  const [asTable, setAsTable] = useState(false);
  const points = chart.points;
  const total = points.reduce((sum, p) => sum + p.netSales, 0);

  const plotW = Math.max(0, width - M.left - M.right);
  const plotH = HEIGHT - M.top - M.bottom;
  const { min, max, ticks } = axis(points.map((p) => p.netSales));
  const span = max - min;
  const y = (v: number) => M.top + ((max - v) / span) * plotH;
  const band = points.length > 0 ? plotW / points.length : 0;
  const barW = Math.max(2, Math.min(28, band - 2, band * 0.7));
  const labelEvery = Math.max(1, Math.ceil(points.length / Math.max(1, Math.floor(plotW / 64))));
  const active: ChartPoint | undefined = hover === null ? undefined : points[hover];

  return (
    <div className="grid grid-cols-[minmax(0,1fr)] gap-3">
      <div className="flex flex-wrap items-baseline justify-between gap-2 px-4 pt-4">
        <h2 className="font-display text-lg font-bold">{t('admin.dashboard.chartTitle')}</h2>
        <div className="flex items-center gap-4 text-sm">
          <span className="text-steel">{t('admin.dashboard.chartTotal', { amount: formatPrice(total) })}</span>
          <button type="button" className="font-semibold underline underline-offset-2" aria-pressed={asTable} onClick={() => setAsTable(!asTable)}>
            {asTable ? t('admin.dashboard.showChart') : t('admin.dashboard.showTable')}
          </button>
        </div>
      </div>
      {asTable ? (
        <div className="max-h-80 overflow-auto px-4 pb-4" tabIndex={0} role="region" aria-label={t('admin.dashboard.chartTitle')}>
          <table className="w-full text-left text-sm">
            <caption className="sr-only">{t('admin.dashboard.chartTitle')}</caption>
            <thead className="border-b border-line text-steel">
              <tr>
                <th scope="col" className="py-2 font-semibold">{t(`admin.dashboard.bucket.${chart.bucket}`)}</th>
                <th scope="col" className="py-2 text-right font-semibold">{t('admin.dashboard.kpi.netSales')}</th>
                <th scope="col" className="py-2 text-right font-semibold">{t('admin.dashboard.kpi.orders')}</th>
              </tr>
            </thead>
            <tbody>
              {points.map((p) => (
                <tr key={p.start} className="border-b border-line last:border-0">
                  <td className="py-2">{formatBucket(p.start, chart.bucket, true)}</td>
                  <td className="py-2 text-right tabular-nums">{formatPrice(p.netSales)}</td>
                  <td className="py-2 text-right tabular-nums">{p.orders}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      ) : (
        <div ref={ref} className="relative min-w-0 overflow-hidden pb-2" onMouseLeave={() => setHover(null)}>
          {width > 0 && (
            <svg width={width} height={HEIGHT} className="block" role="img"
              aria-label={t('admin.dashboard.chartLabel', { count: points.length, amount: formatPrice(total) })}>
              {ticks.map((tick) => (
                <g key={tick}>
                  <line x1={M.left} x2={width - M.right} y1={y(tick)} y2={y(tick)}
                    className={tick === 0 ? 'stroke-steel' : 'stroke-line'} strokeWidth={1} />
                  <text x={M.left - 8} y={y(tick)} dy="0.32em" textAnchor="end" className="fill-steel text-[11px] tabular-nums">
                    {compactMoney(tick)}
                  </text>
                </g>
              ))}
              {points.map((p, i) => {
                const x = M.left + i * band + (band - barW) / 2;
                return (
                  <g key={p.start}>
                    <path d={barPath(x, barW, y(0), y(p.netSales))}
                      className={hover === null || hover === i ? 'fill-ink' : 'fill-ink/30'} />
                    {i % labelEvery === 0 && (
                      <text x={M.left + i * band + band / 2} y={HEIGHT - 8} textAnchor="middle" className="fill-steel text-[11px]">
                        {formatBucket(p.start, chart.bucket)}
                      </text>
                    )}
                    {/* The hit area is the whole column, wider than the bar. */}
                    <rect x={M.left + i * band} y={M.top} width={band} height={plotH} fill="transparent"
                      onMouseEnter={() => setHover(i)} />
                  </g>
                );
              })}
            </svg>
          )}
          {active && hover !== null && (
            <div role="presentation"
              className="pointer-events-none absolute top-2 z-10 min-w-36 rounded-control border border-line bg-paper px-3 py-2 text-sm shadow-md"
              style={{ left: Math.min(Math.max(0, M.left + hover * band + band / 2 - 72), Math.max(0, width - 152)) }}>
              <p className="font-semibold">{formatBucket(active.start, chart.bucket, true)}</p>
              <p className="tabular-nums">{t('admin.dashboard.kpi.netSales')}: {formatPrice(active.netSales)}</p>
              <p className="tabular-nums text-steel">{t('admin.dashboard.ordersCount', { count: active.orders })}</p>
            </div>
          )}
        </div>
      )}
    </div>
  );
}
