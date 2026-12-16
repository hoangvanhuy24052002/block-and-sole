import { useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router';
import { useTranslation } from 'react-i18next';
import { ArrowLeft, PackageCheck, Send, Trash2, XCircle } from 'lucide-react';
import { Badge } from '@/components/ui/Badge';
import { Button, IconButton } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { SelectField, TextAreaField, TextField } from '@/components/ui/Field';
import { Skeleton } from '@/components/ui/States';
import { toast } from '@/components/ui/toast-store';
import { AdminPageHeader, FormAlert, LoadError, Panel } from '@/features/admin/components';
import { formatDateTime } from '@/features/admin/format';
import { actionErrorMessage, statusTone } from '@/features/admin/inventory/options';
import { useLocations, useTransfer, useTransferAction } from '@/features/admin/inventory/queries';
import { SizePicker } from '@/features/admin/inventory/SizePicker';
import type { StockRow, TransferView } from '@/features/admin/inventory/types';

interface DraftLine {
  variantId: number;
  sku: string;
  productName: string;
  colourName: string;
  sizeLabel: string;
  quantity: string;
  available?: number;
}

export function TransferEditorPage() {
  const { t } = useTranslation();
  const { id } = useParams();
  const transferId = id === undefined || id === 'new' ? undefined : Number(id);
  const transfer = useTransfer(transferId);

  if (transferId !== undefined && transfer.isPending) {
    return <div aria-busy="true" className="grid gap-4"><Skeleton className="h-10 w-72" /><Skeleton className="h-64 w-full" /></div>;
  }
  if (transferId !== undefined && transfer.isError) {
    return <LoadError error={transfer.error} onRetry={() => void transfer.refetch()} />;
  }
  const view = transfer.data;
  return (
    <div className="grid gap-6 [&>*]:min-w-0">
      <Link to="/admin/transfers" className="inline-flex items-center gap-1 text-sm font-semibold hover:underline">
        <ArrowLeft className="size-4" aria-hidden="true" />
        {t('admin.transfers.back')}
      </Link>
      <AdminPageHeader
        title={view ? t('admin.transfers.titleNumber', { number: view.number }) : t('admin.transfers.newTitle')}
        description={view ? undefined : t('admin.transfers.newIntro')}
        actions={view && <Badge tone={statusTone(view.status)}>{t(`admin.transferStatus.${view.status}`)}</Badge>}
      />
      {!view || view.status === 'DRAFT' ? (
        <DraftForm key={view?.version ?? 'new'} view={view} />
      ) : view.status === 'IN_TRANSIT' ? (
        <ReceiveForm key={view.version} view={view} />
      ) : (
        <Summary view={view} />
      )}
    </div>
  );
}

function DraftForm({ view }: { view: TransferView | undefined }) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const locations = useLocations();
  const action = useTransferAction();
  const active = (locations.data ?? []).filter((l) => l.active);
  const [from, setFrom] = useState(String(view?.fromLocationId ?? ''));
  const [to, setTo] = useState(String(view?.toLocationId ?? ''));
  const [note, setNote] = useState(view?.note ?? '');
  const [lines, setLines] = useState<DraftLine[]>(() => (view?.lines ?? []).map((l) => ({
    variantId: l.variantId, sku: l.sku, productName: l.productName, colourName: l.colourName, sizeLabel: l.sizeLabel,
    quantity: String(l.quantity), available: l.availableAtSource,
  })));
  const [error, setError] = useState<string | null>(null);
  const [confirm, setConfirm] = useState<'send' | 'cancel' | null>(null);
  const [touched, setTouched] = useState(false);

  const fromId = from ? Number(from) : undefined;
  const add = (row: StockRow) => setLines((current) => [...current, {
    variantId: row.variantId, sku: row.sku, productName: row.productName, colourName: row.colourName,
    sizeLabel: row.sizeLabel, quantity: '1',
    available: fromId === undefined ? undefined : (row.levels.find((l) => l.locationId === fromId)?.available ?? 0),
  }]);
  const lineInvalid = (line: DraftLine) => {
    const q = Number(line.quantity);
    return !Number.isInteger(q) || q < 1 || q > 99999;
  };
  const problems = [
    !from && t('admin.transfers.chooseFrom'),
    !to && t('admin.transfers.chooseTo'),
    from && to && from === to && t('admin.transfers.sameLocation'),
    lines.length === 0 && t('admin.transfers.noLines'),
    lines.some(lineInvalid) && t('admin.lines.quantityInvalid'),
  ].filter(Boolean) as string[];

  const save = async (): Promise<TransferView | null> => {
    setTouched(true);
    setError(null);
    if (problems.length > 0) {
      setError(problems.join(' '));
      return null;
    }
    try {
      const saved = await action.mutateAsync({
        kind: 'save', id: view?.id,
        input: { fromLocationId: Number(from), toLocationId: Number(to), note: note.trim(),
          lines: lines.map((l) => ({ variantId: l.variantId, quantity: Number(l.quantity) })), version: view?.version },
      });
      return saved;
    } catch (e) {
      setError(actionErrorMessage(t, e));
      return null;
    }
  };

  const onSave = async () => {
    const saved = await save();
    if (!saved) return;
    toast.success(t('admin.transfers.saved', { number: saved.number }));
    if (!view) void navigate(`/admin/transfers/${saved.id}`, { replace: true });
  };

  const onConfirm = async () => {
    if (!view || !confirm) return;
    setError(null);
    try {
      await action.mutateAsync({ kind: confirm, id: view.id, version: view.version });
      toast.success(confirm === 'send' ? t('admin.transfers.sent', { number: view.number }) : t('admin.transfers.cancelled', { number: view.number }));
    } catch (e) {
      setError(actionErrorMessage(t, e));
    } finally {
      setConfirm(null);
    }
  };

  const dirty = view !== undefined && (String(view.fromLocationId) !== from || String(view.toLocationId) !== to
    || (view.note ?? '') !== note || JSON.stringify(view.lines.map((l) => [l.variantId, l.quantity]))
      !== JSON.stringify(lines.map((l) => [l.variantId, Number(l.quantity)])));

  return (
    <form noValidate className="grid gap-6 [&>*]:min-w-0" onSubmit={(event) => { event.preventDefault(); void onSave(); }}>
      <FormAlert message={error} />
      <Panel className="grid gap-4 p-4 sm:grid-cols-2">
        <SelectField label={t('admin.transfers.from')} required value={from} onChange={(e) => setFrom(e.target.value)}
          error={touched && !from ? t('admin.transfers.chooseFrom') : undefined}
          options={[{ value: '', label: t('admin.choose') }, ...active.map((l) => ({ value: String(l.id), label: `${l.name} (${l.code})` }))]} />
        <SelectField label={t('admin.transfers.toLabel')} required value={to} onChange={(e) => setTo(e.target.value)}
          error={!touched ? undefined : !to ? t('admin.transfers.chooseTo') : from === to ? t('admin.transfers.sameLocation') : undefined}
          options={[{ value: '', label: t('admin.choose') }, ...active.map((l) => ({ value: String(l.id), label: `${l.name} (${l.code})` }))]} />
        <div className="sm:col-span-2">
          <TextAreaField label={t('admin.transfers.note')} hint={t('admin.optional')} rows={2} maxLength={500} value={note}
            onChange={(e) => setNote(e.target.value)} />
        </div>
      </Panel>

      <Panel className="grid gap-4 p-4">
        <h2 className="font-display text-lg font-bold">{t('admin.lines.title')}</h2>
        {lines.length === 0 ? (
          <p className="text-steel">{t('admin.transfers.noLines')}</p>
        ) : (
          <ul className="grid gap-2">
            {lines.map((line, index) => (
              <li key={line.variantId} className="flex flex-wrap items-end justify-between gap-3 border-b border-line pb-3 last:border-0">
                <div className="min-w-48 flex-1 text-sm">
                  <p className="font-semibold">{line.productName}</p>
                  <p className="text-steel">
                    {line.colourName} · {line.sizeLabel} · <span className="font-mono">{line.sku}</span>
                    {line.available !== undefined && ` · ${t('admin.lines.availableAtSource', { count: line.available })}`}
                  </p>
                </div>
                <div className="w-28">
                  <TextField label={t('admin.lines.quantity')} type="number" inputMode="numeric" min={1} max={99999}
                    value={line.quantity} error={touched && lineInvalid(line) ? t('admin.lines.quantityInvalid') : undefined}
                    onChange={(e) => setLines(lines.map((l, i) => i === index ? { ...l, quantity: e.target.value } : l))} />
                </div>
                <IconButton label={t('admin.lines.removeNamed', { name: `${line.productName} ${line.sizeLabel}` })}
                  onClick={() => setLines(lines.filter((_, i) => i !== index))}>
                  <Trash2 className="size-4" aria-hidden="true" />
                </IconButton>
              </li>
            ))}
          </ul>
        )}
        <SizePicker locationId={fromId} chosen={lines.map((l) => l.variantId)} onAdd={add} />
      </Panel>

      <div className="flex flex-wrap justify-end gap-3">
        {view && (
          <Button variant="ghost" icon={<XCircle className="size-4" aria-hidden="true" />} onClick={() => setConfirm('cancel')}>
            {t('admin.transfers.cancelTransfer')}
          </Button>
        )}
        <Button type="submit" variant={view ? 'secondary' : 'primary'} loading={action.isPending && !confirm}>
          {t('admin.transfers.saveDraft')}
        </Button>
        {view && (
          <Button icon={<Send className="size-4" aria-hidden="true" />} disabled={dirty} onClick={() => setConfirm('send')}>
            {t('admin.transfers.send')}
          </Button>
        )}
      </div>
      {dirty && <p className="text-right text-sm text-steel">{t('admin.transfers.saveBeforeSend')}</p>}

      <Dialog open={confirm !== null} onClose={() => setConfirm(null)}
        title={confirm === 'send' ? t('admin.transfers.sendTitle') : t('admin.transfers.cancelTitle')}
        description={confirm === 'send' ? t('admin.transfers.sendBody') : t('admin.transfers.cancelDraftBody')}
        footer={
          <div className="flex justify-end gap-3">
            <Button variant="ghost" onClick={() => setConfirm(null)}>{t('common.cancel')}</Button>
            <Button loading={action.isPending} onClick={() => void onConfirm()}>
              {confirm === 'send' ? t('admin.transfers.send') : t('admin.transfers.cancelTransfer')}
            </Button>
          </div>
        }>
        <span />
      </Dialog>
    </form>
  );
}

function ReceiveForm({ view }: { view: TransferView }) {
  const { t } = useTranslation();
  const action = useTransferAction();
  const [received, setReceived] = useState<Record<number, string>>(
    () => Object.fromEntries(view.lines.map((l) => [l.id, String(l.quantity)])));
  const [error, setError] = useState<string | null>(null);
  const [cancelling, setCancelling] = useState(false);
  const invalid = view.lines.some((l) => {
    const q = Number(received[l.id]);
    return received[l.id] === '' || !Number.isInteger(q) || q < 0 || q > l.quantity;
  });
  const short = view.lines.reduce((sum, l) => sum + Math.max(0, l.quantity - (Number(received[l.id]) || 0)), 0);

  const receive = async () => {
    setError(null);
    if (invalid) {
      setError(t('admin.transfers.receivedInvalid'));
      return;
    }
    try {
      await action.mutateAsync({ kind: 'receive', id: view.id, input: {
        version: view.version, lines: view.lines.map((l) => ({ lineId: l.id, quantity: Number(received[l.id]) })) } });
      toast.success(t('admin.transfers.receivedToast', { number: view.number }));
    } catch (e) {
      setError(actionErrorMessage(t, e));
    }
  };

  const cancel = async () => {
    setError(null);
    try {
      await action.mutateAsync({ kind: 'cancel', id: view.id, version: view.version });
      toast.success(t('admin.transfers.cancelled', { number: view.number }));
    } catch (e) {
      setError(actionErrorMessage(t, e));
    } finally {
      setCancelling(false);
    }
  };

  return (
    <form noValidate className="grid gap-6 [&>*]:min-w-0" onSubmit={(event) => { event.preventDefault(); void receive(); }}>
      <FormAlert message={error} />
      <Route view={view} />
      <Panel className="grid gap-4 p-4">
        <div>
          <h2 className="font-display text-lg font-bold">{t('admin.transfers.receiveTitle')}</h2>
          <p className="text-sm text-steel">{t('admin.transfers.receiveIntro', { location: view.toName })}</p>
        </div>
        <ul className="grid gap-2">
          {view.lines.map((line) => (
            <li key={line.id} className="flex flex-wrap items-end justify-between gap-3 border-b border-line pb-3 last:border-0">
              <div className="min-w-48 flex-1 text-sm">
                <p className="font-semibold">{line.productName}</p>
                <p className="text-steel">{line.colourName} · {line.sizeLabel} · <span className="font-mono">{line.sku}</span></p>
                <p>{t('admin.transfers.sentQty', { count: line.quantity })}</p>
              </div>
              <div className="w-32">
                <TextField label={t('admin.transfers.receivedQty')} type="number" inputMode="numeric" min={0} max={line.quantity}
                  value={received[line.id] ?? ''} onChange={(e) => setReceived({ ...received, [line.id]: e.target.value })} />
              </div>
            </li>
          ))}
        </ul>
        {!invalid && short > 0 && (
          <p className="text-sm font-medium text-brick" aria-live="polite">{t('admin.transfers.shortWarning', { count: short })}</p>
        )}
      </Panel>
      <div className="flex flex-wrap justify-end gap-3">
        <Button variant="ghost" icon={<XCircle className="size-4" aria-hidden="true" />} onClick={() => setCancelling(true)}>
          {t('admin.transfers.cancelTransfer')}
        </Button>
        <Button type="submit" loading={action.isPending && !cancelling} icon={<PackageCheck className="size-4" aria-hidden="true" />}>
          {t('admin.transfers.receive')}
        </Button>
      </div>
      <Dialog open={cancelling} onClose={() => setCancelling(false)} title={t('admin.transfers.cancelTitle')}
        description={t('admin.transfers.cancelInTransitBody', { location: view.fromName })}
        footer={
          <div className="flex justify-end gap-3">
            <Button variant="ghost" onClick={() => setCancelling(false)}>{t('common.cancel')}</Button>
            <Button loading={action.isPending} onClick={() => void cancel()}>{t('admin.transfers.cancelTransfer')}</Button>
          </div>
        }>
        <span />
      </Dialog>
    </form>
  );
}

function Route({ view }: { view: TransferView }) {
  const { t } = useTranslation();
  return (
    <Panel className="grid gap-3 p-4 text-sm sm:grid-cols-3">
      <div><p className="text-steel">{t('admin.transfers.from')}</p><p className="font-semibold">{view.fromName}</p></div>
      <div><p className="text-steel">{t('admin.transfers.toLabel')}</p><p className="font-semibold">{view.toName}</p></div>
      <div>
        <p className="text-steel">{t('admin.transfers.timeline')}</p>
        <ul>
          <li>{t('admin.transfers.createdBy', { when: formatDateTime(view.createdAt), who: view.createdBy ?? '—' })}</li>
          {view.sentAt && <li>{t('admin.transfers.sentBy', { when: formatDateTime(view.sentAt), who: view.sentBy ?? '—' })}</li>}
          {view.receivedAt && <li>{t('admin.transfers.receivedBy', { when: formatDateTime(view.receivedAt), who: view.receivedBy ?? '—' })}</li>}
        </ul>
      </div>
      {view.note && <p className="sm:col-span-3">{view.note}</p>}
    </Panel>
  );
}

function Summary({ view }: { view: TransferView }) {
  const { t } = useTranslation();
  return (
    <div className="grid gap-6 [&>*]:min-w-0">
      <Route view={view} />
      <Panel>
        <div className="overflow-x-auto" tabIndex={0} role="region" aria-label={t('admin.lines.title')}>
        <table className="w-full min-w-[36rem] text-left text-sm">
          <caption className="sr-only">{t('admin.lines.title')}</caption>
          <thead className="border-b border-line text-steel">
            <tr>
              <th scope="col" className="px-4 py-3 font-semibold">{t('admin.stock.size')}</th>
              <th scope="col" className="px-4 py-3 text-right font-semibold">{t('admin.transfers.sentCol')}</th>
              <th scope="col" className="px-4 py-3 text-right font-semibold">{t('admin.transfers.receivedCol')}</th>
            </tr>
          </thead>
          <tbody>
            {view.lines.map((line) => (
              <tr key={line.id} className="border-b border-line last:border-0">
                <td className="px-4 py-3">
                  <p className="font-semibold">{line.productName}</p>
                  <p className="text-steel">{line.colourName} · {line.sizeLabel} · <span className="font-mono">{line.sku}</span></p>
                </td>
                <td className="px-4 py-3 text-right tabular-nums">{line.quantity}</td>
                <td className="px-4 py-3 text-right tabular-nums">
                  {line.receivedQuantity ?? '—'}
                  {line.receivedQuantity !== undefined && line.receivedQuantity < line.quantity && (
                    <span className="block text-brick">{t('admin.transfers.lineShort', { count: line.quantity - line.receivedQuantity })}</span>
                  )}
                </td>
              </tr>
            ))}
          </tbody>
        </table>
        </div>
      </Panel>
    </div>
  );
}
