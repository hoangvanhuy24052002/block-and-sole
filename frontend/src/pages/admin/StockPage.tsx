import { useState, type ReactNode } from 'react';
import { useSearchParams } from 'react-router';
import { useTranslation } from 'react-i18next';
import { AlertTriangle, Boxes, Download, History, ImageOff, PackageX, Search, SlidersHorizontal, Truck, Warehouse } from 'lucide-react';
import { Badge } from '@/components/ui/Badge';
import { Button } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { SelectField, TextAreaField, TextField } from '@/components/ui/Field';
import { EmptyState, Skeleton } from '@/components/ui/States';
import { toast } from '@/components/ui/toast-store';
import { useSession } from '@/features/auth/queries';
import { AdminPageHeader, FormAlert, LoadError, Pagination, Panel } from '@/features/admin/components';
import { formatDateTime, saveErrorMessage } from '@/features/admin/format';
import { hasPermission } from '@/features/admin/nav';
import { ADJUST_MODES, ADJUST_REASONS, actionErrorMessage, adjustedOnHand, signed } from '@/features/admin/inventory/options';
import { useAdjustStock, useMovements, useStock, useStockReport, type StockFilters } from '@/features/admin/inventory/queries';
import type { AdjustMode, AdjustReason, LocationTotals, StockRow } from '@/features/admin/inventory/types';
import { formatMoney } from '@/features/admin/products/options';
import { apiDownload } from '@/lib/api';

export function StockPage() {
  const { t } = useTranslation();
  const { data: session } = useSession();
  const canAdjust = hasPermission(session?.user, 'stock.manage');
  const [params, setParams] = useSearchParams();
  const filters: StockFilters = {
    q: params.get('q') ?? '',
    status: (params.get('status') ?? '') as StockFilters['status'],
    page: Math.max(1, Number(params.get('page')) || 1),
  };
  const stock = useStock(filters);
  const report = useStockReport();
  const [draft, setDraft] = useState({ q: filters.q, status: filters.status });
  const [adjusting, setAdjusting] = useState<StockRow | null>(null);
  const [history, setHistory] = useState<StockRow | null>(null);
  const [exporting, setExporting] = useState(false);
  const locations = report.data?.locations ?? [];

  const apply = (next: { q: string; status: string; page?: number }) => {
    const out: Record<string, string> = {};
    if (next.q.trim()) out.q = next.q.trim();
    if (next.status) out.status = next.status;
    if (next.page && next.page > 1) out.page = String(next.page);
    setParams(out);
  };

  const exportCsv = async () => {
    setExporting(true);
    try {
      await apiDownload('/admin/inventory/export.csv', `stock-${new Date().toISOString().slice(0, 10)}.csv`, { accept: 'text/csv' });
    } catch (error) {
      toast.error(saveErrorMessage(t, error));
    } finally {
      setExporting(false);
    }
  };

  const rows = stock.data?.items ?? [];

  return (
    <div className="grid gap-6 [&>*]:min-w-0">
      <AdminPageHeader
        title={t('admin.stock.title')}
        description={t('admin.stock.pageIntro')}
        actions={
          <Button variant="secondary" loading={exporting} icon={<Download className="size-4" aria-hidden="true" />}
            onClick={() => void exportCsv()}>
            {t('admin.csv.export')}
          </Button>
        }
      />

      <section aria-labelledby="stock-summary" className="grid gap-4">
        <h2 id="stock-summary" className="sr-only">{t('admin.stock.summary')}</h2>
        {report.isPending ? (
          <div className="grid grid-cols-2 gap-4 lg:grid-cols-5" aria-busy="true">
            {[0, 1, 2, 3, 4].map((n) => <Skeleton key={n} className="h-28 w-full" />)}
          </div>
        ) : report.isError ? (
          <LoadError error={report.error} onRetry={() => void report.refetch()} />
        ) : (
          <>
            <ul className="grid grid-cols-2 gap-4 lg:grid-cols-5">
              <StatCard tone="brick" icon={<PackageX className="size-5" aria-hidden="true" />}
                value={report.data.alerts.out} label={t('admin.stock.outCard')}
                action={report.data.alerts.out > 0 ? { label: t('admin.stock.showOut'), onClick: () => { setDraft({ q: '', status: 'OUT' }); apply({ q: '', status: 'OUT' }); } } : undefined} />
              <StatCard tone="amber" icon={<AlertTriangle className="size-5" aria-hidden="true" />}
                value={report.data.alerts.low} label={t('admin.stock.lowCard', { count: report.data.alerts.threshold })}
                action={report.data.alerts.low > 0 ? { label: t('admin.stock.showLow'), onClick: () => { setDraft({ q: '', status: 'LOW' }); apply({ q: '', status: 'LOW' }); } } : undefined} />
              <StatCard tone="sky" icon={<Truck className="size-5" aria-hidden="true" />}
                value={report.data.inTransit} label={t('admin.stock.inTransitCard')} />
              <StatCard tone="mint" icon={<Boxes className="size-5" aria-hidden="true" />}
                value={report.data.onOrder} label={t('admin.stock.onOrderCard')} />
              {report.data.costVisible && report.data.stockValue !== undefined && (
                <StatCard tone="violet" icon={<Warehouse className="size-5" aria-hidden="true" />}
                  value={formatMoney(report.data.stockValue)} label={t('admin.stock.valueCard')} />
              )}
            </ul>
            <LocationTable locations={locations} costVisible={report.data.costVisible} />
          </>
        )}
      </section>

      <Panel>
        <form
          role="search"
          className="flex flex-wrap items-end gap-3 border-b border-line p-4"
          onSubmit={(event) => {
            event.preventDefault();
            apply(draft);
          }}
        >
          <div className="min-w-56 flex-1">
            <TextField label={t('admin.stock.search')} type="search" value={draft.q}
              onChange={(e) => setDraft({ ...draft, q: e.target.value })} />
          </div>
          <div className="w-48">
            <SelectField label={t('admin.stock.level')} value={draft.status}
              onChange={(e) => setDraft({ ...draft, status: e.target.value as StockFilters['status'] })}
              options={[{ value: '', label: t('admin.stock.allLevels') },
                { value: 'LOW', label: t('admin.stockStatus.LOW') }, { value: 'OUT', label: t('admin.stockStatus.OUT') }]} />
          </div>
          <Button type="submit" variant="secondary" icon={<Search className="size-4" aria-hidden="true" />}>
            {t('admin.search')}
          </Button>
        </form>

        {stock.isPending ? (
          <div aria-busy="true" className="grid gap-2 p-4">
            {[0, 1, 2, 3].map((n) => <Skeleton key={n} className="h-14 w-full" />)}
          </div>
        ) : stock.isError ? (
          <LoadError error={stock.error} onRetry={() => void stock.refetch()} />
        ) : rows.length === 0 ? (
          <EmptyState icon={<Boxes className="size-8" aria-hidden="true" />}
            title={filters.q || filters.status ? t('admin.stock.noMatch') : t('admin.stock.empty')} />
        ) : (
          <div className="overflow-x-auto">
            <table className="w-full min-w-[60rem] text-left">
              <caption className="sr-only">{t('admin.stock.tableCaption')}</caption>
              <thead className="border-b border-line text-sm text-steel">
                <tr>
                  <th scope="col" className="px-4 py-3 font-semibold">{t('admin.stock.size')}</th>
                  {locations.map((l) => (
                    <th key={l.locationId} scope="col" className="px-3 py-3 text-right font-semibold">
                      <abbr title={l.name} className="no-underline">{l.code}</abbr>
                    </th>
                  ))}
                  <th scope="col" className="px-3 py-3 text-right font-semibold">{t('admin.stock.available')}</th>
                  <th scope="col" className="px-3 py-3 font-semibold">{t('admin.status')}</th>
                  <th scope="col" className="px-4 py-3 text-right font-semibold">{t('admin.actions')}</th>
                </tr>
              </thead>
              <tbody>
                {rows.map((row) => (
                  <tr key={row.variantId} className="border-b border-line last:border-0">
                    <td className="px-4 py-3">
                      <div className="flex items-center gap-3">
                        <div className="grid size-12 shrink-0 place-items-center overflow-hidden rounded-control bg-offwhite">
                          {row.thumbnailUrl ? (
                            <img src={row.thumbnailUrl} alt="" width={48} height={48} loading="lazy" className="size-full object-contain" />
                          ) : (
                            <ImageOff className="size-4 text-steel" aria-hidden="true" />
                          )}
                        </div>
                        <div className="min-w-0">
                          <p className="font-semibold">{row.productName}</p>
                          <p className="text-sm text-steel">
                            {t('admin.stock.colourSize', { colour: row.colourName, size: row.sizeLabel })} · <span className="font-mono">{row.sku}</span>
                          </p>
                        </div>
                      </div>
                    </td>
                    {locations.map((l) => {
                      const level = row.levels.find((x) => x.locationId === l.locationId);
                      return (
                        <td key={l.locationId} className="px-3 py-3 text-right text-sm tabular-nums">
                          {level ? level.onHand : 0}
                          {level && level.reserved > 0 && (
                            <span className="block text-xs text-steel">{t('admin.stock.held', { count: level.reserved })}</span>
                          )}
                        </td>
                      );
                    })}
                    <td className="px-3 py-3 text-right font-semibold tabular-nums">{row.available}</td>
                    <td className="px-3 py-3">
                      {row.status === 'OUT' ? <Badge tone="sale">{t('admin.stockStatus.OUT')}</Badge>
                        : row.status === 'LOW' ? <Badge tone="accent">{t('admin.stockStatus.LOW')}</Badge>
                          : row.status === 'OK' ? <Badge tone="success">{t('admin.stockStatus.OK')}</Badge>
                            : <Badge>{t('admin.stockStatus.notSold')}</Badge>}
                    </td>
                    <td className="px-4 py-3">
                      <div className="flex justify-end gap-2">
                        {canAdjust && (
                          <Button size="sm" variant="secondary" icon={<SlidersHorizontal className="size-4" aria-hidden="true" />}
                            aria-label={t('admin.stock.adjustNamed', { name: `${row.productName} ${row.colourName} ${row.sizeLabel}` })}
                            onClick={() => setAdjusting(row)}>
                            {t('admin.stock.adjust')}
                          </Button>
                        )}
                        <Button size="sm" variant="ghost" icon={<History className="size-4" aria-hidden="true" />}
                          aria-label={t('admin.stock.historyNamed', { name: `${row.productName} ${row.colourName} ${row.sizeLabel}` })}
                          onClick={() => setHistory(row)}>
                          {t('admin.stock.history')}
                        </Button>
                      </div>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </Panel>
      {stock.data && (
        <Pagination page={stock.data.page} pageSize={stock.data.pageSize} total={stock.data.total}
          onPage={(page) => apply({ q: filters.q, status: filters.status, page })} />
      )}

      <Dialog open={adjusting !== null} onClose={() => setAdjusting(null)} title={t('admin.stock.adjustTitle')}
        description={adjusting ? `${adjusting.productName} · ${adjusting.colourName} · ${adjusting.sizeLabel}` : undefined}>
        {adjusting && <AdjustForm row={adjusting} locations={locations} onDone={() => setAdjusting(null)} />}
      </Dialog>
      <Dialog open={history !== null} onClose={() => setHistory(null)} title={t('admin.stock.historyTitle')}
        description={history ? `${history.productName} · ${history.colourName} · ${history.sizeLabel} · ${history.sku}` : undefined}>
        {history && <MovementList variantId={history.variantId} />}
      </Dialog>
    </div>
  );
}

const CARD_TONES = {
  brick: ['bg-brick-soft', 'text-brick'],
  amber: ['bg-curb-soft', 'text-ink'],
  sky: ['bg-offwhite', 'text-charcoal'],
  mint: ['bg-moss-soft', 'text-moss'],
  violet: ['bg-paper', 'text-ink'],
} as const;

/** A summary tile, as in the admin reference: tinted panel, icon, big number, label. */
function StatCard({ tone, icon, value, label, action }: {
  tone: keyof typeof CARD_TONES; icon: ReactNode; value: ReactNode; label: string;
  action?: { label: string; onClick: () => void };
}) {
  return (
    <li className={`grid content-start gap-2 rounded-card border border-line p-4 ${CARD_TONES[tone][0]}`}>
      <span className={`grid size-9 place-items-center rounded-full bg-paper ${CARD_TONES[tone][1]}`}>{icon}</span>
      <p className="font-display text-2xl font-extrabold tabular-nums">{value}</p>
      <p className="text-sm font-medium text-ink">{label}</p>
      {action && (
        <button type="button" onClick={action.onClick}
          className="justify-self-start text-sm font-semibold underline underline-offset-2 hover:no-underline">
          {action.label}
        </button>
      )}
    </li>
  );
}

function LocationTable({ locations, costVisible }: { locations: LocationTotals[]; costVisible: boolean }) {
  const { t } = useTranslation();
  return (
    <Panel>
      <div className="overflow-x-auto" tabIndex={0} role="region" aria-label={t('admin.stock.byLocation')}>
      <table className="w-full min-w-[40rem] text-left">
        <caption className="px-4 pt-4 text-left font-display text-lg font-bold">{t('admin.stock.byLocation')}</caption>
        <thead className="border-b border-line text-sm text-steel">
          <tr>
            <th scope="col" className="px-4 py-3 font-semibold">{t('admin.locations.location')}</th>
            <th scope="col" className="px-3 py-3 text-right font-semibold">{t('admin.stock.skus')}</th>
            <th scope="col" className="px-3 py-3 text-right font-semibold">{t('admin.stock.onHand')}</th>
            <th scope="col" className="px-3 py-3 text-right font-semibold">{t('admin.stock.reservedCol')}</th>
            <th scope="col" className="px-3 py-3 text-right font-semibold">{t('admin.stock.available')}</th>
            {costVisible && <th scope="col" className="px-4 py-3 text-right font-semibold">{t('admin.stock.value')}</th>}
          </tr>
        </thead>
        <tbody>
          {locations.map((l) => (
            <tr key={l.locationId} className="border-b border-line last:border-0 text-sm">
              <th scope="row" className="px-4 py-3 font-normal">
                <span className="font-semibold">{l.name}</span>
                <span className="block text-steel">
                  {l.code} · {t(`admin.locationType.${l.type}`)}{l.shipsOnline ? ` · ${t('admin.locations.shipsOnline')}` : ''}
                </span>
              </th>
              <td className="px-3 py-3 text-right tabular-nums">{l.skus}</td>
              <td className="px-3 py-3 text-right tabular-nums">{l.onHand}</td>
              <td className="px-3 py-3 text-right tabular-nums">{l.reserved}</td>
              <td className="px-3 py-3 text-right font-semibold tabular-nums">{l.available}</td>
              {costVisible && <td className="px-4 py-3 text-right tabular-nums">{formatMoney(l.stockValue ?? 0)}</td>}
            </tr>
          ))}
        </tbody>
      </table>
      </div>
    </Panel>
  );
}

function AdjustForm({ row, locations, onDone }: { row: StockRow; locations: LocationTotals[]; onDone: () => void }) {
  const { t } = useTranslation();
  const adjust = useAdjustStock();
  const [locationId, setLocationId] = useState(String(row.levels[0]?.locationId ?? locations[0]?.locationId ?? ''));
  const [mode, setMode] = useState<AdjustMode>('ADD');
  const [quantity, setQuantity] = useState('');
  const [reason, setReason] = useState<AdjustReason>('COUNT');
  const [note, setNote] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [quantityError, setQuantityError] = useState<string | undefined>();
  const level = row.levels.find((l) => l.locationId === Number(locationId)) ?? { onHand: 0, reserved: 0 };
  const amount = Number(quantity);
  const valid = quantity !== '' && Number.isInteger(amount) && amount >= 0 && amount <= 99999;
  const after = valid ? adjustedOnHand(level.onHand, level.reserved, mode, amount) : null;

  const submit = async () => {
    setError(null);
    setQuantityError(undefined);
    if (!valid || (mode !== 'SET' && amount === 0)) {
      setQuantityError(t('admin.stock.quantityInvalid'));
      return;
    }
    if (after === null) {
      setQuantityError(t('admin.stock.belowReserved', { count: level.reserved }));
      return;
    }
    try {
      await adjust.mutateAsync({ variantId: row.variantId, locationId: Number(locationId), mode, quantity: amount, reason,
        note: note.trim() || undefined });
      toast.success(t('admin.stock.adjusted', { sku: row.sku }));
      onDone();
    } catch (e) {
      setError(actionErrorMessage(t, e));
    }
  };

  return (
    <form noValidate className="grid gap-4" onSubmit={(event) => { event.preventDefault(); void submit(); }}>
      <FormAlert message={error} />
      <SelectField label={t('admin.locations.location')} required value={locationId} onChange={(e) => setLocationId(e.target.value)}
        options={locations.map((l) => ({ value: String(l.locationId), label: `${l.name} (${l.code})` }))} />
      <p className="text-sm text-steel" aria-live="polite">
        {t('admin.stock.currently', { onHand: level.onHand, reserved: level.reserved })}
      </p>
      <fieldset className="grid gap-2">
        <legend className="mb-1 text-sm font-semibold">{t('admin.stock.change')}</legend>
        <div className="flex flex-wrap gap-2">
          {ADJUST_MODES.map((m) => (
            <label key={m} className="flex cursor-pointer items-center gap-2 rounded-control border border-line px-3 py-2 text-sm has-[:checked]:border-ink has-[:checked]:bg-offwhite">
              <input type="radio" name="mode" value={m} checked={mode === m} onChange={() => setMode(m)} className="accent-ink" />
              {t(`admin.adjustMode.${m}`)}
            </label>
          ))}
        </div>
      </fieldset>
      <TextField label={mode === 'SET' ? t('admin.stock.countedQuantity') : t('admin.stock.quantity')} required type="number"
        inputMode="numeric" min={0} max={99999} value={quantity} error={quantityError}
        onChange={(e) => setQuantity(e.target.value)} />
      {valid && after !== null && (
        <p className="text-sm font-medium" aria-live="polite">{t('admin.stock.preview', { before: level.onHand, after })}</p>
      )}
      <SelectField label={t('admin.stock.reason')} required value={reason} onChange={(e) => setReason(e.target.value as AdjustReason)}
        options={ADJUST_REASONS.map((r) => ({ value: r, label: t(`admin.adjustReason.${r}`) }))} />
      <TextAreaField label={t('admin.stock.note')} hint={t('admin.optional')} maxLength={300} rows={2} value={note}
        onChange={(e) => setNote(e.target.value)} />
      <div className="flex justify-end gap-3">
        <Button variant="ghost" onClick={onDone}>{t('common.cancel')}</Button>
        <Button type="submit" loading={adjust.isPending}>{t('admin.stock.saveAdjustment')}</Button>
      </div>
    </form>
  );
}

function MovementList({ variantId }: { variantId: number }) {
  const { t } = useTranslation();
  const [page, setPage] = useState(1);
  const movements = useMovements({ variantId, page });
  if (movements.isPending) return <Skeleton className="h-40 w-full" />;
  if (movements.isError) return <LoadError error={movements.error} onRetry={() => void movements.refetch()} />;
  if (movements.data.items.length === 0) return <p className="text-steel">{t('admin.stock.noHistory')}</p>;
  return (
    <div className="grid gap-2">
      <ol className="grid gap-2">
        {movements.data.items.map((m) => (
          <li key={m.id} className="grid gap-1 rounded-control border border-line p-3 text-sm">
            <div className="flex flex-wrap items-baseline justify-between gap-2">
              <p className="font-semibold">
                {t(`admin.movementReason.${m.reason}`, m.reason)}
                {m.adjustmentReason && ` · ${t(`admin.adjustReason.${m.adjustmentReason}`)}`}
              </p>
              <p className="font-mono tabular-nums">
                {m.onHandChange !== 0 && t('admin.stock.onHandChange', { change: signed(m.onHandChange) })}
                {m.onHandChange !== 0 && m.reservedChange !== 0 && ' · '}
                {m.reservedChange !== 0 && t('admin.stock.reservedChange', { change: signed(m.reservedChange) })}
              </p>
            </div>
            <p className="text-steel">
              {m.locationName} · {formatDateTime(m.createdAt)}{m.userName ? ` · ${m.userName}` : ''}{m.reference ? ` · ${m.reference}` : ''}
            </p>
            {m.note && <p>{m.note}</p>}
          </li>
        ))}
      </ol>
      <Pagination page={movements.data.page} pageSize={movements.data.pageSize} total={movements.data.total} onPage={setPage} />
    </div>
  );
}
