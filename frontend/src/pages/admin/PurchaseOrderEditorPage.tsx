import { useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router';
import { useTranslation } from 'react-i18next';
import { ArrowLeft, Download, PackageCheck, Send, Trash2, XCircle } from 'lucide-react';
import { Badge } from '@/components/ui/Badge';
import { Button, IconButton } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { SelectField, TextAreaField, TextField } from '@/components/ui/Field';
import { Skeleton } from '@/components/ui/States';
import { toast } from '@/components/ui/toast-store';
import { useSession } from '@/features/auth/queries';
import { AdminPageHeader, FormAlert, LoadError, Panel } from '@/features/admin/components';
import { formatDateTime, saveErrorMessage } from '@/features/admin/format';
import { hasPermission } from '@/features/admin/nav';
import { actionErrorMessage, costTotal, statusTone } from '@/features/admin/inventory/options';
import { useLocations, usePurchaseOrder, usePurchaseOrderAction, useSuppliers } from '@/features/admin/inventory/queries';
import { SizePicker } from '@/features/admin/inventory/SizePicker';
import type { PurchaseOrderView, StockRow } from '@/features/admin/inventory/types';
import { formatMoney } from '@/features/admin/products/options';
import { apiDownload } from '@/lib/api';

interface DraftLine {
  variantId: number;
  sku: string;
  productName: string;
  colourName: string;
  sizeLabel: string;
  quantity: string;
  unitCost: string;
}

const COST = /^\d{1,8}(\.\d{1,2})?$/;

export function PurchaseOrderEditorPage() {
  const { t } = useTranslation();
  const { id } = useParams();
  const orderId = id === undefined || id === 'new' ? undefined : Number(id);
  const order = usePurchaseOrder(orderId);
  const [downloading, setDownloading] = useState(false);

  if (orderId !== undefined && order.isPending) {
    return <div aria-busy="true" className="grid gap-4"><Skeleton className="h-10 w-72" /><Skeleton className="h-64 w-full" /></div>;
  }
  if (orderId !== undefined && order.isError) return <LoadError error={order.error} onRetry={() => void order.refetch()} />;
  const view = order.data;

  const download = async () => {
    if (!view) return;
    setDownloading(true);
    try {
      await apiDownload(`/admin/purchase-orders/${view.id}/pdf`, `${view.number}.pdf`, { accept: 'application/pdf' });
    } catch (error) {
      toast.error(saveErrorMessage(t, error));
    } finally {
      setDownloading(false);
    }
  };

  return (
    <div className="grid gap-6 [&>*]:min-w-0">
      <Link to="/admin/purchase-orders" className="inline-flex items-center gap-1 text-sm font-semibold hover:underline">
        <ArrowLeft className="size-4" aria-hidden="true" />
        {t('admin.purchaseOrders.back')}
      </Link>
      <AdminPageHeader
        title={view ? t('admin.purchaseOrders.titleNumber', { number: view.number }) : t('admin.purchaseOrders.newTitle')}
        description={view ? undefined : t('admin.purchaseOrders.newIntro')}
        actions={view && (
          <>
            <Badge tone={statusTone(view.status)}>{t(`admin.poStatus.${view.status}`)}</Badge>
            <Button variant="secondary" loading={downloading} icon={<Download className="size-4" aria-hidden="true" />}
              onClick={() => void download()}>
              {t('admin.purchaseOrders.pdf')}
            </Button>
          </>
        )}
      />
      {!view || view.status === 'DRAFT' ? (
        <DraftForm key={view?.version ?? 'new'} view={view} />
      ) : (
        <OpenOrder key={view.version} view={view} />
      )}
    </div>
  );
}

function DraftForm({ view }: { view: PurchaseOrderView | undefined }) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const { data: session } = useSession();
  const costAccess = hasPermission(session?.user, 'cost.view');
  const suppliers = useSuppliers();
  const locations = useLocations();
  const action = usePurchaseOrderAction();
  const [supplierId, setSupplierId] = useState(String(view?.supplierId ?? ''));
  const [locationId, setLocationId] = useState(String(view?.locationId ?? ''));
  const [expectedOn, setExpectedOn] = useState(view?.expectedOn ?? '');
  const [note, setNote] = useState(view?.note ?? '');
  const [lines, setLines] = useState<DraftLine[]>(() => (view?.lines ?? []).map((l) => ({
    variantId: l.variantId, sku: l.sku, productName: l.productName, colourName: l.colourName, sizeLabel: l.sizeLabel,
    quantity: String(l.quantityOrdered), unitCost: l.unitCost === undefined ? '' : l.unitCost.toFixed(2),
  })));
  const [error, setError] = useState<string | null>(null);
  const [touched, setTouched] = useState(false);
  const [confirm, setConfirm] = useState<'send' | 'cancel' | null>(null);

  const qtyInvalid = (l: DraftLine) => !Number.isInteger(Number(l.quantity)) || Number(l.quantity) < 1 || Number(l.quantity) > 99999;
  const costInvalid = (l: DraftLine) => costAccess && l.unitCost.trim() !== '' && !COST.test(l.unitCost.trim());
  const total = costAccess ? costTotal(lines.filter((l) => !qtyInvalid(l) && !costInvalid(l)).map((l) => ({
    quantity: Number(l.quantity), unitCost: l.unitCost.trim() === '' ? null : Number(l.unitCost) }))) : null;
  const problems = [
    !supplierId && t('admin.purchaseOrders.chooseSupplier'),
    !locationId && t('admin.purchaseOrders.chooseLocation'),
    lines.length === 0 && t('admin.purchaseOrders.noLines'),
    lines.some(qtyInvalid) && t('admin.lines.quantityInvalid'),
    lines.some(costInvalid) && t('admin.lines.costInvalid'),
  ].filter(Boolean) as string[];

  const add = (row: StockRow) => setLines((current) => [...current, {
    variantId: row.variantId, sku: row.sku, productName: row.productName, colourName: row.colourName,
    sizeLabel: row.sizeLabel, quantity: '1', unitCost: '',
  }]);

  const onSave = async () => {
    setTouched(true);
    setError(null);
    if (problems.length > 0) {
      setError(problems.join(' '));
      return;
    }
    try {
      const saved = await action.mutateAsync({ kind: 'save', id: view?.id, input: {
        supplierId: Number(supplierId), locationId: Number(locationId), expectedOn: expectedOn || null, note: note.trim(),
        lines: lines.map((l) => ({ variantId: l.variantId, quantity: Number(l.quantity),
          ...(costAccess ? { unitCost: l.unitCost.trim() === '' ? null : Number(l.unitCost) } : {}) })),
        version: view?.version } });
      toast.success(t('admin.purchaseOrders.saved', { number: saved.number }));
      if (!view) void navigate(`/admin/purchase-orders/${saved.id}`, { replace: true });
    } catch (e) {
      setError(actionErrorMessage(t, e));
    }
  };

  const onConfirm = async () => {
    if (!view || !confirm) return;
    setError(null);
    try {
      await action.mutateAsync({ kind: confirm, id: view.id, version: view.version });
      toast.success(confirm === 'send' ? t('admin.purchaseOrders.sent', { number: view.number })
        : t('admin.purchaseOrders.cancelled', { number: view.number }));
    } catch (e) {
      setError(actionErrorMessage(t, e));
    } finally {
      setConfirm(null);
    }
  };

  const dirty = view !== undefined && (String(view.supplierId) !== supplierId || String(view.locationId) !== locationId
    || (view.expectedOn ?? '') !== expectedOn || (view.note ?? '') !== note
    || JSON.stringify(view.lines.map((l) => [l.variantId, l.quantityOrdered, l.unitCost === undefined ? '' : l.unitCost.toFixed(2)]))
      !== JSON.stringify(lines.map((l) => [l.variantId, Number(l.quantity), l.unitCost.trim() === '' ? '' : Number(l.unitCost).toFixed(2)])));
  const supplierOptions = (suppliers.data ?? []).filter((s) => s.active || String(s.id) === supplierId);

  return (
    <form noValidate className="grid gap-6 [&>*]:min-w-0" onSubmit={(event) => { event.preventDefault(); void onSave(); }}>
      <FormAlert message={error} />
      <Panel className="grid gap-4 p-4 sm:grid-cols-2">
        <SelectField label={t('admin.purchaseOrders.supplier')} required value={supplierId} onChange={(e) => setSupplierId(e.target.value)}
          error={touched && !supplierId ? t('admin.purchaseOrders.chooseSupplier') : undefined}
          options={[{ value: '', label: t('admin.choose') }, ...supplierOptions.map((s) => ({ value: String(s.id), label: s.name }))]} />
        <SelectField label={t('admin.purchaseOrders.deliverTo')} required value={locationId} onChange={(e) => setLocationId(e.target.value)}
          error={touched && !locationId ? t('admin.purchaseOrders.chooseLocation') : undefined}
          options={[{ value: '', label: t('admin.choose') },
            ...(locations.data ?? []).filter((l) => l.active).map((l) => ({ value: String(l.id), label: `${l.name} (${l.code})` }))]} />
        <TextField label={t('admin.purchaseOrders.expected')} hint={t('admin.optional')} type="date" value={expectedOn}
          onChange={(e) => setExpectedOn(e.target.value)} />
        <TextAreaField label={t('admin.purchaseOrders.note')} hint={t('admin.optional')} rows={2} maxLength={500} value={note}
          onChange={(e) => setNote(e.target.value)} />
      </Panel>

      <Panel className="grid gap-4 p-4">
        <h2 className="font-display text-lg font-bold">{t('admin.lines.title')}</h2>
        {!costAccess && <p className="text-sm text-steel">{t('admin.purchaseOrders.costHidden')}</p>}
        {lines.length === 0 ? (
          <p className="text-steel">{t('admin.purchaseOrders.noLines')}</p>
        ) : (
          <ul className="grid gap-2">
            {lines.map((line, index) => (
              <li key={line.variantId} className="flex flex-wrap items-end justify-between gap-3 border-b border-line pb-3 last:border-0">
                <div className="min-w-48 flex-1 text-sm">
                  <p className="font-semibold">{line.productName}</p>
                  <p className="text-steel">{line.colourName} · {line.sizeLabel} · <span className="font-mono">{line.sku}</span></p>
                </div>
                <div className="w-28">
                  <TextField label={t('admin.lines.quantity')} type="number" inputMode="numeric" min={1} max={99999}
                    value={line.quantity} error={touched && qtyInvalid(line) ? t('admin.lines.quantityInvalid') : undefined}
                    onChange={(e) => setLines(lines.map((l, i) => i === index ? { ...l, quantity: e.target.value } : l))} />
                </div>
                {costAccess && (
                  <div className="w-32">
                    <TextField label={t('admin.lines.unitCost')} inputMode="decimal" value={line.unitCost}
                      error={touched && costInvalid(line) ? t('admin.lines.costInvalid') : undefined}
                      onChange={(e) => setLines(lines.map((l, i) => i === index ? { ...l, unitCost: e.target.value } : l))} />
                  </div>
                )}
                <IconButton label={t('admin.lines.removeNamed', { name: `${line.productName} ${line.sizeLabel}` })}
                  onClick={() => setLines(lines.filter((_, i) => i !== index))}>
                  <Trash2 className="size-4" aria-hidden="true" />
                </IconButton>
              </li>
            ))}
          </ul>
        )}
        {costAccess && total !== null && (
          <p className="text-right font-semibold" aria-live="polite">{t('admin.purchaseOrders.totalIs', { total: formatMoney(total) })}</p>
        )}
        <SizePicker chosen={lines.map((l) => l.variantId)} onAdd={add} />
      </Panel>

      <div className="flex flex-wrap justify-end gap-3">
        {view && (
          <Button variant="ghost" icon={<XCircle className="size-4" aria-hidden="true" />} onClick={() => setConfirm('cancel')}>
            {t('admin.purchaseOrders.cancelOrder')}
          </Button>
        )}
        <Button type="submit" variant={view ? 'secondary' : 'primary'} loading={action.isPending && !confirm}>
          {t('admin.purchaseOrders.saveDraft')}
        </Button>
        {view && (
          <Button icon={<Send className="size-4" aria-hidden="true" />} disabled={dirty} onClick={() => setConfirm('send')}>
            {t('admin.purchaseOrders.markSent')}
          </Button>
        )}
      </div>
      {dirty && <p className="text-right text-sm text-steel">{t('admin.purchaseOrders.saveBeforeSend')}</p>}

      <Dialog open={confirm !== null} onClose={() => setConfirm(null)}
        title={confirm === 'send' ? t('admin.purchaseOrders.sendTitle') : t('admin.purchaseOrders.cancelTitle')}
        description={confirm === 'send' ? t('admin.purchaseOrders.sendBody') : t('admin.purchaseOrders.cancelBody')}
        footer={
          <div className="flex justify-end gap-3">
            <Button variant="ghost" onClick={() => setConfirm(null)}>{t('common.cancel')}</Button>
            <Button loading={action.isPending} onClick={() => void onConfirm()}>
              {confirm === 'send' ? t('admin.purchaseOrders.markSent') : t('admin.purchaseOrders.cancelOrder')}
            </Button>
          </div>
        }>
        <span />
      </Dialog>
    </form>
  );
}

function OpenOrder({ view }: { view: PurchaseOrderView }) {
  const { t } = useTranslation();
  const { data: session } = useSession();
  const canReceive = hasPermission(session?.user, 'stock.manage');
  const action = usePurchaseOrderAction();
  const open = view.status === 'SENT' || view.status === 'PARTLY_RECEIVED';
  const [received, setReceived] = useState<Record<number, string>>(() =>
    Object.fromEntries(view.lines.map((l) => [l.id, String(l.quantityOrdered - l.quantityReceived)])));
  const [error, setError] = useState<string | null>(null);
  const [cancelling, setCancelling] = useState(false);
  const due = (l: PurchaseOrderView['lines'][number]) => l.quantityOrdered - l.quantityReceived;
  const invalid = view.lines.some((l) => {
    const raw = received[l.id] ?? '';
    const q = Number(raw);
    return raw === '' || !Number.isInteger(q) || q < 0 || q > due(l);
  });
  const units = view.lines.reduce((sum, l) => sum + (Number(received[l.id]) || 0), 0);

  const receive = async () => {
    setError(null);
    if (invalid || units === 0) {
      setError(t('admin.purchaseOrders.receivedInvalid'));
      return;
    }
    try {
      const saved = await action.mutateAsync({ kind: 'receive', id: view.id, input: { version: view.version,
        lines: view.lines.filter((l) => due(l) > 0).map((l) => ({ lineId: l.id, quantity: Number(received[l.id]) })) } });
      toast.success(t('admin.purchaseOrders.receivedToast', { count: units, number: saved.number }));
    } catch (e) {
      setError(actionErrorMessage(t, e));
    }
  };

  const cancel = async () => {
    setError(null);
    try {
      await action.mutateAsync({ kind: 'cancel', id: view.id, version: view.version });
      toast.success(t('admin.purchaseOrders.cancelled', { number: view.number }));
    } catch (e) {
      setError(actionErrorMessage(t, e));
    } finally {
      setCancelling(false);
    }
  };

  return (
    <form noValidate className="grid gap-6 [&>*]:min-w-0" onSubmit={(event) => { event.preventDefault(); void receive(); }}>
      <FormAlert message={error} />
      <Panel className="grid gap-3 p-4 text-sm sm:grid-cols-3">
        <div>
          <p className="text-steel">{t('admin.purchaseOrders.supplier')}</p>
          <p className="font-semibold">{view.supplierName}</p>
          {view.supplierEmail && <p>{view.supplierEmail}</p>}
        </div>
        <div>
          <p className="text-steel">{t('admin.purchaseOrders.deliverTo')}</p>
          <p className="font-semibold">{view.locationName}</p>
          {view.expectedOn && <p>{t('admin.purchaseOrders.expectedOn', { date: view.expectedOn })}</p>}
        </div>
        <div>
          <p className="text-steel">{t('admin.transfers.timeline')}</p>
          <ul>
            <li>{t('admin.transfers.createdBy', { when: formatDateTime(view.createdAt), who: view.createdBy ?? '—' })}</li>
            {view.sentAt && <li>{t('admin.purchaseOrders.sentOn', { when: formatDateTime(view.sentAt) })}</li>}
            {view.receivedAt && <li>{t('admin.purchaseOrders.receivedOn', { when: formatDateTime(view.receivedAt) })}</li>}
            {view.cancelledAt && <li>{t('admin.purchaseOrders.cancelledOn', { when: formatDateTime(view.cancelledAt) })}</li>}
          </ul>
        </div>
        {view.note && <p className="sm:col-span-3">{view.note}</p>}
      </Panel>

      <Panel>
        <div className="overflow-x-auto" tabIndex={0} role="region" aria-label={t('admin.lines.title')}>
        <table className="w-full min-w-[40rem] text-left text-sm">
          <caption className="px-4 pt-4 text-left font-display text-lg font-bold">
            {open && canReceive ? t('admin.purchaseOrders.receiveTitle') : t('admin.lines.title')}
          </caption>
          <thead className="border-b border-line text-steel">
            <tr>
              <th scope="col" className="px-4 py-3 font-semibold">{t('admin.stock.size')}</th>
              <th scope="col" className="px-3 py-3 text-right font-semibold">{t('admin.purchaseOrders.ordered')}</th>
              <th scope="col" className="px-3 py-3 text-right font-semibold">{t('admin.purchaseOrders.received')}</th>
              {view.costVisible && <th scope="col" className="px-3 py-3 text-right font-semibold">{t('admin.lines.unitCost')}</th>}
              {open && canReceive && <th scope="col" className="px-4 py-3 font-semibold">{t('admin.purchaseOrders.receiveNow')}</th>}
            </tr>
          </thead>
          <tbody>
            {view.lines.map((line) => (
              <tr key={line.id} className="border-b border-line last:border-0">
                <td className="px-4 py-3">
                  <p className="font-semibold">{line.productName}</p>
                  <p className="text-steel">{line.colourName} · {line.sizeLabel} · <span className="font-mono">{line.sku}</span></p>
                </td>
                <td className="px-3 py-3 text-right tabular-nums">{line.quantityOrdered}</td>
                <td className="px-3 py-3 text-right tabular-nums">{line.quantityReceived}</td>
                {view.costVisible && (
                  <td className="px-3 py-3 text-right tabular-nums">{line.unitCost === undefined ? '—' : formatMoney(line.unitCost)}</td>
                )}
                {open && canReceive && (
                  <td className="px-4 py-2">
                    {due(line) > 0 ? (
                      <input type="number" inputMode="numeric" min={0} max={due(line)} value={received[line.id] ?? ''}
                        aria-label={t('admin.purchaseOrders.receiveFor', { sku: line.sku })}
                        className="h-11 w-28 rounded-control border border-line bg-paper px-3 hover:border-steel"
                        onChange={(e) => setReceived({ ...received, [line.id]: e.target.value })} />
                    ) : (
                      <span className="text-steel">{t('admin.purchaseOrders.complete')}</span>
                    )}
                  </td>
                )}
              </tr>
            ))}
          </tbody>
        </table>
        </div>
        {view.costVisible && view.totalCost !== undefined && (
          <p className="px-4 py-3 text-right font-semibold">{t('admin.purchaseOrders.totalIs', { total: formatMoney(view.totalCost) })}</p>
        )}
      </Panel>

      {open && (
        <div className="flex flex-wrap justify-end gap-3">
          <Button variant="ghost" icon={<XCircle className="size-4" aria-hidden="true" />} onClick={() => setCancelling(true)}>
            {t('admin.purchaseOrders.cancelOrder')}
          </Button>
          {canReceive && (
            <Button type="submit" loading={action.isPending && !cancelling} icon={<PackageCheck className="size-4" aria-hidden="true" />}>
              {t('admin.purchaseOrders.receive', { count: units })}
            </Button>
          )}
        </div>
      )}
      <Dialog open={cancelling} onClose={() => setCancelling(false)} title={t('admin.purchaseOrders.cancelTitle')}
        description={view.status === 'PARTLY_RECEIVED' ? t('admin.purchaseOrders.cancelRemainderBody') : t('admin.purchaseOrders.cancelBody')}
        footer={
          <div className="flex justify-end gap-3">
            <Button variant="ghost" onClick={() => setCancelling(false)}>{t('common.cancel')}</Button>
            <Button loading={action.isPending} onClick={() => void cancel()}>{t('admin.purchaseOrders.cancelOrder')}</Button>
          </div>
        }>
        <span />
      </Dialog>
    </form>
  );
}
