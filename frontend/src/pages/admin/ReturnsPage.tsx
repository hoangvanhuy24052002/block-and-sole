import { useState } from 'react';
import { Link, useParams, useSearchParams } from 'react-router';
import { useTranslation } from 'react-i18next';
import { ArrowLeft, Check, CircleDollarSign, ClipboardCheck, Inbox, PackageCheck, RotateCcw, Search, XCircle } from 'lucide-react';
import { Badge } from '@/components/ui/Badge';
import { Button } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { SelectField, TextAreaField, TextField } from '@/components/ui/Field';
import { EmptyState, Skeleton } from '@/components/ui/States';
import { toast } from '@/components/ui/toast-store';
import { cn } from '@/lib/cn';
import { useSession } from '@/features/auth/queries';
import { AdminPageHeader, FormAlert, LoadError, Pagination, Panel, StatCard } from '@/features/admin/components';
import { formatDateTime } from '@/features/admin/format';
import { hasPermission } from '@/features/admin/nav';
import { formatMoney } from '@/features/admin/products/options';
import { CONDITIONS, checkRefund, returnErrorMessage, type RefundLine, type RefundProblem } from '@/features/admin/returns/options';
import { useAdminReturn, useAdminReturns, useReturnAction, useReturnCounts } from '@/features/admin/returns/queries';
import type { AdminReturn, ItemCondition, ReturnFilters } from '@/features/admin/returns/types';
import { returnTone } from '@/features/returns/format';
import type { ReturnStatus } from '@/features/returns/types';

// Work order: the steps a return moves through, then the ones not accepted.
const TABS: ReadonlyArray<'' | ReturnStatus> = ['', 'REQUESTED', 'APPROVED', 'RECEIVED', 'COMPLETED', 'REJECTED'];

/** /admin/returns: the returns queue. Tinted tiles for what waits at each step, then tabs, search and the list. */
export function ReturnsPage() {
  const { t } = useTranslation();
  const [params, setParams] = useSearchParams();
  const filters: ReturnFilters = {
    q: params.get('q') ?? '',
    status: params.get('status') ?? '',
    page: Math.max(1, Number(params.get('page')) || 1),
  };
  const [q, setQ] = useState(filters.q);
  const list = useAdminReturns(filters);
  const counts = useReturnCounts();

  const apply = (next: Partial<ReturnFilters>) => {
    const merged = { ...filters, ...next, page: next.page ?? 1 };
    const out: Record<string, string> = {};
    if (merged.q) out.q = merged.q;
    if (merged.status) out.status = merged.status;
    if (merged.page > 1) out.page = String(merged.page);
    setParams(out);
  };
  const c = counts.data;
  const show = (status: ReturnStatus) => apply({ status });

  return (
    <div className="grid gap-6 [&>*]:min-w-0">
      <AdminPageHeader title={t('admin.returns.title')} description={t('admin.returns.intro')} />

      <section aria-labelledby="return-queue">
        <h2 id="return-queue" className="sr-only">{t('admin.returns.queue')}</h2>
        {counts.isPending ? (
          <div className="grid grid-cols-2 gap-4 lg:grid-cols-3" aria-busy="true">
            {[0, 1, 2].map((n) => <Skeleton key={n} className="h-28 w-full" />)}
          </div>
        ) : counts.isError || !c ? (
          <LoadError error={counts.error} onRetry={() => void counts.refetch()} />
        ) : (
          <ul className="grid grid-cols-2 gap-4 lg:grid-cols-3">
            <StatCard tone="amber" icon={<Inbox className="size-5" aria-hidden="true" />} value={c.requested}
              label={t('admin.returns.toReview')}
              action={c.requested > 0 ? { label: t('admin.orders.showThem'), onClick: () => show('REQUESTED') } : undefined} />
            <StatCard tone="sky" icon={<PackageCheck className="size-5" aria-hidden="true" />} value={c.approved}
              label={t('admin.returns.onTheWay')}
              action={c.approved > 0 ? { label: t('admin.orders.showThem'), onClick: () => show('APPROVED') } : undefined} />
            <StatCard tone="brick" icon={<CircleDollarSign className="size-5" aria-hidden="true" />} value={c.received}
              label={t('admin.returns.toRefund')}
              action={c.received > 0 ? { label: t('admin.orders.showThem'), onClick: () => show('RECEIVED') } : undefined} />
          </ul>
        )}
      </section>

      <Panel>
        <nav aria-label={t('admin.returns.tabs')} className="flex gap-1 overflow-x-auto border-b border-line px-2">
          {TABS.map((tab) => (
            <button key={tab || 'all'} type="button" aria-current={filters.status === tab ? 'page' : undefined}
              onClick={() => apply({ status: tab })}
              className={cn('whitespace-nowrap border-b-2 px-3 py-3 text-sm font-semibold',
                filters.status === tab ? 'border-ink text-ink' : 'border-transparent text-steel hover:text-ink')}>
              {tab ? t(`returns.status.${tab}`) : t('admin.returns.all')}
              {tab && c ? <span className="ml-1.5 tabular-nums text-steel">{c[tab.toLowerCase() as keyof typeof c]}</span> : null}
            </button>
          ))}
        </nav>
        <form role="search" className="flex flex-wrap items-end gap-3 border-b border-line p-4"
          onSubmit={(event) => { event.preventDefault(); apply({ q: q.trim() }); }}>
          <div className="min-w-0 flex-1 basis-64">
            <TextField label={t('admin.returns.search')} type="search" value={q} onChange={(e) => setQ(e.target.value)} />
          </div>
          <Button type="submit" variant="secondary" icon={<Search className="size-4" aria-hidden="true" />}>{t('admin.search')}</Button>
          {filters.q && (
            <Button variant="ghost" onClick={() => { setQ(''); apply({ q: '' }); }}>{t('admin.orders.clear')}</Button>
          )}
        </form>

        {list.isPending ? (
          <div aria-busy="true" className="grid gap-2 p-4">
            {[0, 1, 2].map((n) => <Skeleton key={n} className="h-14 w-full" />)}
          </div>
        ) : list.isError ? (
          <LoadError error={list.error} onRetry={() => void list.refetch()} />
        ) : list.data.items.length === 0 ? (
          <EmptyState icon={<RotateCcw className="size-8" aria-hidden="true" />}
            title={filters.q || filters.status ? t('admin.returns.noMatch') : t('admin.returns.empty')} />
        ) : (
          <div className="overflow-x-auto" tabIndex={0} role="region" aria-label={t('admin.returns.title')}>
            <table className="w-full min-w-[56rem] text-left text-sm">
              <caption className="sr-only">{t('admin.returns.title')}</caption>
              <thead className="border-b border-line text-steel">
                <tr>
                  <th scope="col" className="px-4 py-3 font-semibold">{t('admin.returns.return')}</th>
                  <th scope="col" className="px-3 py-3 font-semibold">{t('admin.orders.customer')}</th>
                  <th scope="col" className="px-3 py-3 font-semibold">{t('admin.returns.kind')}</th>
                  <th scope="col" className="px-3 py-3 font-semibold">{t('admin.returns.reason')}</th>
                  <th scope="col" className="px-3 py-3 font-semibold">{t('admin.status')}</th>
                  <th scope="col" className="px-3 py-3 text-right font-semibold">{t('admin.orders.items')}</th>
                  <th scope="col" className="px-4 py-3 text-right font-semibold">{t('admin.returns.refunded')}</th>
                </tr>
              </thead>
              <tbody>
                {list.data.items.map((row) => (
                  <tr key={row.returnNumber} className="border-b border-line last:border-0">
                    <td className="px-4 py-3">
                      <Link to={`/admin/returns/${row.returnNumber}`} className="font-mono font-semibold hover:underline">{row.returnNumber}</Link>
                      <p className="text-steel">{row.orderNumber} · {formatDateTime(row.createdAt)}</p>
                    </td>
                    <td className="px-3 py-3">
                      <p className="font-semibold">{row.customerName}{row.guest && <span className="ml-2 font-normal text-steel">({t('admin.orders.guest')})</span>}</p>
                      <p className="text-steel">{row.email}</p>
                    </td>
                    <td className="px-3 py-3">
                      <p>{t(`returns.type.${row.type}`)}</p>
                      <p className="text-steel">{t(`returns.method.${row.method}`)}</p>
                    </td>
                    <td className="px-3 py-3">{t(`returns.reason.${row.reason}`)}</td>
                    <td className="px-3 py-3"><Badge tone={returnTone(row.status)}>{t(`returns.status.${row.status}`)}</Badge></td>
                    <td className="px-3 py-3 text-right tabular-nums">{row.units}</td>
                    <td className="px-4 py-3 text-right tabular-nums">{row.refundAmount !== undefined ? formatMoney(row.refundAmount) : '—'}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </Panel>
      {list.data && (
        <Pagination page={list.data.page} pageSize={list.data.pageSize} total={list.data.total} onPage={(p) => apply({ page: p })} />
      )}
    </div>
  );
}

type DialogKind = 'reject' | 'receive' | 'refund' | null;

/** /admin/returns/:number: one return with the next step on top. */
export function ReturnDetailPage() {
  const { t } = useTranslation();
  const { number = '' } = useParams();
  const view = useAdminReturn(number);
  const { data: session } = useSession();
  const canList = hasPermission(session?.user, 'returns.manage') || hasPermission(session?.user, 'returns.receive');
  return (
    <div className="grid gap-6 [&>*]:min-w-0">
      {canList && (
        <Link to="/admin/returns" className="inline-flex items-center gap-1 justify-self-start text-sm font-semibold hover:underline">
          <ArrowLeft className="size-4" aria-hidden="true" />{t('admin.returns.back')}
        </Link>
      )}
      {view.isPending ? (
        <div aria-busy="true" className="grid gap-4"><Skeleton className="h-10 w-72" /><Skeleton className="h-64 w-full" /></div>
      ) : view.isError ? (
        <LoadError error={view.error} onRetry={() => void view.refetch()} />
      ) : (
        <ReturnView view={view.data} />
      )}
    </div>
  );
}

function ReturnView({ view }: { view: AdminReturn }) {
  const { t } = useTranslation();
  const { data: session } = useSession();
  const action = useReturnAction(view.returnNumber);
  const [dialog, setDialog] = useState<DialogKind>(null);
  const [error, setError] = useState<string | null>(null);
  const canOrders = hasPermission(session?.user, 'order.view');
  const a = view.actions;
  const exchange = view.type === 'EXCHANGE';

  const approve = async () => {
    setError(null);
    try {
      await action.mutateAsync({ kind: 'approve' });
      toast.success(t('admin.returns.approvedToast'));
    } catch (e) {
      setError(returnErrorMessage(t, e));
    }
  };

  const orderLink = (n: string) => (canOrders
    ? <Link to={`/admin/orders/${n}`} className="font-mono font-semibold underline underline-offset-4">{n}</Link>
    : <span className="font-mono font-semibold">{n}</span>);

  return (
    <>
      <AdminPageHeader
        title={t(exchange ? 'admin.returns.exchangeTitle' : 'admin.returns.returnTitle', { number: view.returnNumber })}
        description={t('admin.returns.askedOn', { when: formatDateTime(view.createdAt) })} />

      <Panel className="grid gap-4 p-4">
        <div className="flex flex-wrap items-center gap-2">
          <Badge tone={returnTone(view.status)}>{t(`returns.status.${view.status}`)}</Badge>
          <Badge>{t(`returns.type.${view.type}`)}</Badge>
          <Badge>{t(`returns.method.${view.method}`)}</Badge>
          <span className="text-sm text-steel">{t('admin.returns.forOrder')} {orderLink(view.orderNumber)}</span>
        </div>
        <FormAlert message={error} />
        <p className="text-sm">{t(`admin.returns.next.${nextKey(view)}`)}</p>
        {Object.values(a).some(Boolean) && (
          <div className="flex flex-wrap gap-3">
            {a.approve && (
              <Button loading={action.isPending} icon={<Check className="size-4" aria-hidden="true" />} onClick={() => void approve()}>
                {exchange ? t('admin.returns.approveExchange') : t('admin.returns.approve')}
              </Button>
            )}
            {a.receive && (
              <Button icon={<ClipboardCheck className="size-4" aria-hidden="true" />} onClick={() => setDialog('receive')}>
                {t('admin.returns.receive')}
              </Button>
            )}
            {a.refund && (
              <Button icon={<CircleDollarSign className="size-4" aria-hidden="true" />} onClick={() => setDialog('refund')}>
                {t('admin.returns.refund')}
              </Button>
            )}
            {a.reject && (
              <Button variant="ghost" icon={<XCircle className="size-4" aria-hidden="true" />} onClick={() => setDialog('reject')}>
                {t('admin.returns.reject')}
              </Button>
            )}
          </div>
        )}
      </Panel>

      <div className="grid gap-6 lg:grid-cols-[minmax(0,2fr)_minmax(0,1fr)] [&>*]:min-w-0">
        <div className="grid content-start gap-6 [&>*]:min-w-0">
          <Panel>
            <div className="overflow-x-auto" tabIndex={0} role="region" aria-label={t('admin.returns.items')}>
              <table className="w-full min-w-[40rem] text-left text-sm">
                <caption className="px-4 pt-4 text-left font-display text-lg font-bold">{t('admin.returns.items')}</caption>
                <thead className="border-b border-line text-steel">
                  <tr>
                    <th scope="col" className="px-4 py-3 font-semibold">{t('admin.orders.item')}</th>
                    <th scope="col" className="px-3 py-3 text-right font-semibold">{t('admin.orders.qty')}</th>
                    <th scope="col" className="px-3 py-3 font-semibold">{t('admin.returns.condition')}</th>
                    <th scope="col" className="px-4 py-3 text-right font-semibold">
                      {exchange ? t('admin.returns.newSize') : t('admin.returns.paid')}
                    </th>
                  </tr>
                </thead>
                <tbody>
                  {view.items.map((item) => (
                    <tr key={item.id} className="border-b border-line align-top last:border-0">
                      <td className="px-4 py-3">
                        <p className="font-semibold">{item.brand} {item.name}</p>
                        <p className="text-steel">{item.colourway} · {item.size} · <span className="font-mono">{item.sku}</span></p>
                      </td>
                      <td className="px-3 py-3 text-right tabular-nums">{item.quantity}</td>
                      <td className="px-3 py-3">
                        {item.condition ? t(`admin.returns.conditionName.${item.condition}`) : '—'}
                        {item.inspectionNote && <p className="text-steel">{item.inspectionNote}</p>}
                      </td>
                      <td className="px-4 py-3 text-right tabular-nums">
                        {exchange ? (
                          <>{item.exchangeSize}<p className="font-mono text-steel">{item.exchangeSku}</p></>
                        ) : (
                          <>
                            <p>{formatMoney(item.maxRefund)}</p>
                            {item.refundAmount !== undefined && (
                              <p className="font-semibold">{t('admin.returns.refundedAmount', { amount: formatMoney(item.refundAmount) })}</p>
                            )}
                            {item.refundNote && <p className="text-steel">{item.refundNote}</p>}
                          </>
                        )}
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
            {!exchange && (
              <dl className="grid gap-1 border-t border-line p-4 text-sm sm:ml-auto sm:w-80">
                {view.deliveryRefund > 0 && <Line label={t('admin.returns.deliveryRefund')} value={formatMoney(view.deliveryRefund)} />}
                <Line label={t('admin.returns.orderRefundable')} value={formatMoney(view.orderRefundable)} />
                {view.refundAmount !== undefined && (
                  <Line label={t('admin.returns.refunded')} value={formatMoney(view.refundAmount)} strong />
                )}
              </dl>
            )}
          </Panel>
        </div>

        <div className="grid content-start gap-6 [&>*]:min-w-0">
          <Panel className="grid gap-3 p-4 text-sm">
            <h2 className="font-display text-lg font-bold">{t('admin.returns.customer')}</h2>
            <p>
              <span className="font-semibold">{view.customerName}</span>
              {view.guest && <span className="ml-2 text-steel">({t('admin.orders.guest')})</span>}
              <span className="block text-steel">{view.email}</span>
            </p>
            <dl className="grid gap-2">
              <div><dt className="text-steel">{t('admin.returns.reason')}</dt><dd className="font-semibold">{t(`returns.reason.${view.reason}`)}</dd></div>
              {view.comment && <div><dt className="text-steel">{t('admin.returns.comment')}</dt><dd className="whitespace-pre-line">{view.comment}</dd></div>}
              {view.decisionNote && <div><dt className="text-steel">{t('admin.returns.decision')}</dt><dd>{view.decisionNote}</dd></div>}
              {view.receivedAt && <div><dt className="text-steel">{t('admin.returns.receivedAt')}</dt><dd>{view.receivedAt.name}</dd></div>}
              {view.replacementOrderNumber && (
                <div>
                  <dt className="text-steel">{t('admin.returns.replacement')}</dt>
                  <dd>
                    {orderLink(view.replacementOrderNumber)}
                    {view.replacementStatus && <span className="ml-2 text-steel">({t(`orders.status.${view.replacementStatus as 'CONFIRMED'}`)})</span>}
                  </dd>
                </div>
              )}
            </dl>
          </Panel>
          <Panel className="grid gap-3 p-4">
            <h2 className="font-display text-lg font-bold">{t('admin.orders.timeline')}</h2>
            <ol className="grid gap-3 border-l-2 border-line pl-4 text-sm">
              {view.history.map((h, i) => (
                <li key={`${h.toStatus}-${i}`}>
                  <p className="font-semibold">{t(`returns.status.${h.toStatus}`)}</p>
                  <p className="text-steel">{formatDateTime(h.at)}{h.by ? ` · ${h.by}` : ''}</p>
                  {h.note && <p>{h.note}</p>}
                </li>
              ))}
            </ol>
          </Panel>
        </div>
      </div>

      {dialog === 'reject' && <RejectDialog view={view} onClose={() => setDialog(null)} />}
      {dialog === 'receive' && <ReceiveDialog view={view} onClose={() => setDialog(null)} />}
      {dialog === 'refund' && <RefundDialog view={view} onClose={() => setDialog(null)} />}
    </>
  );
}

function nextKey(view: AdminReturn) {
  if (view.status === 'APPROVED') return view.method === 'STORE' ? 'APPROVED_STORE' : 'APPROVED_MAIL';
  if (view.status === 'COMPLETED' && view.type === 'EXCHANGE') return 'COMPLETED_EXCHANGE';
  return view.status;
}

function Line({ label, value, strong = false }: { label: string; value: string; strong?: boolean }) {
  return (
    <div className={cn('flex justify-between gap-4', strong && 'border-t border-line pt-2 font-bold')}>
      <dt>{label}</dt>
      <dd className="tabular-nums">{value}</dd>
    </div>
  );
}

function DialogButtons({ onClose, busy, submit, form }: { onClose: () => void; busy: boolean; submit: string; form: string }) {
  const { t } = useTranslation();
  return (
    <div className="flex flex-wrap justify-end gap-3">
      <Button variant="ghost" onClick={onClose}>{t('common.cancel')}</Button>
      <Button type="submit" form={form} loading={busy}>{submit}</Button>
    </div>
  );
}

function RejectDialog({ view, onClose }: { view: AdminReturn; onClose: () => void }) {
  const { t } = useTranslation();
  const action = useReturnAction(view.returnNumber);
  const [reason, setReason] = useState('');
  const [error, setError] = useState<string | undefined>();
  const [formError, setFormError] = useState<string | null>(null);

  const submit = async () => {
    const text = reason.trim();
    if (text.length < 5 || text.length > 300) return setError(t('admin.orders.cancelReasonInvalid'));
    setError(undefined);
    setFormError(null);
    try {
      await action.mutateAsync({ kind: 'reject', reason: text });
      toast.success(t('admin.returns.rejectedToast'));
      onClose();
    } catch (e) {
      setFormError(returnErrorMessage(t, e));
    }
  };

  return (
    <Dialog open onClose={onClose} title={t('admin.returns.rejectTitle', { number: view.returnNumber })}
      description={view.type === 'EXCHANGE' && view.replacementOrderNumber ? t('admin.returns.rejectExchange') : t('admin.returns.rejectIntro')}
      footer={<DialogButtons onClose={onClose} busy={action.isPending} submit={t('admin.returns.confirmReject')} form="reject-form" />}>
      <form id="reject-form" noValidate className="grid gap-4" onSubmit={(event) => { event.preventDefault(); void submit(); }}>
        <FormAlert message={formError} />
        <TextAreaField label={t('admin.returns.rejectReason')} required rows={3} maxLength={300} value={reason} error={error}
          hint={t('admin.orders.cancelReasonHint')} onChange={(e) => setReason(e.target.value)} />
      </form>
    </Dialog>
  );
}

function ReceiveDialog({ view, onClose }: { view: AdminReturn; onClose: () => void }) {
  const { t } = useTranslation();
  const action = useReturnAction(view.returnNumber);
  const [location, setLocation] = useState(view.assignedStore ? '' : String(view.locations[0]?.id ?? ''));
  const [conditions, setConditions] = useState<Record<number, ItemCondition | ''>>({});
  const [notes, setNotes] = useState<Record<number, string>>({});
  const [missing, setMissing] = useState<Record<number, 'condition' | 'note'>>({});
  const [formError, setFormError] = useState<string | null>(null);

  const submit = async () => {
    const problems: Record<number, 'condition' | 'note'> = {};
    for (const item of view.items) {
      const condition = conditions[item.id];
      if (!condition) problems[item.id] = 'condition';
      else if (condition === 'REFUSED' && !(notes[item.id] ?? '').trim()) problems[item.id] = 'note';
    }
    setMissing(problems);
    if (Object.keys(problems).length > 0) return;
    setFormError(null);
    try {
      await action.mutateAsync({
        kind: 'receive',
        ...(view.assignedStore ? {} : { locationId: Number(location) }),
        items: view.items.map((item) => {
          const note = (notes[item.id] ?? '').trim();
          return { returnItemId: item.id, condition: conditions[item.id] as ItemCondition, ...(note ? { note } : {}) };
        }),
      });
      toast.success(t(view.type === 'EXCHANGE' ? 'admin.returns.exchangeDoneToast' : 'admin.returns.receivedToast'));
      onClose();
    } catch (e) {
      setFormError(returnErrorMessage(t, e));
    }
  };

  return (
    <Dialog open onClose={onClose} title={t('admin.returns.receiveTitle', { number: view.returnNumber })}
      description={t(view.type === 'EXCHANGE' ? 'admin.returns.receiveExchange' : 'admin.returns.receiveIntro')}
      footer={<DialogButtons onClose={onClose} busy={action.isPending} submit={t('admin.returns.confirmReceive')} form="receive-form" />}>
      <form id="receive-form" noValidate className="grid gap-5" onSubmit={(event) => { event.preventDefault(); void submit(); }}>
        <FormAlert message={formError} />
        {view.assignedStore ? (
          <p className="text-sm">{t('admin.returns.receivingAt', { store: view.assignedStore.name })}</p>
        ) : (
          <SelectField label={t('admin.returns.location')} required value={location} onChange={(e) => setLocation(e.target.value)}
            options={view.locations.map((l) => ({ value: String(l.id), label: l.name }))} />
        )}
        {view.items.map((item) => (
          <fieldset key={item.id} className="grid gap-3 rounded-card border border-line p-3">
            <legend className="px-1 text-sm font-semibold">
              {item.quantity} × {item.brand} {item.name} · {item.size}
            </legend>
            <SelectField label={t('admin.returns.condition')} required value={conditions[item.id] ?? ''}
              error={missing[item.id] === 'condition' ? t('admin.returns.chooseCondition') : undefined}
              onChange={(e) => setConditions({ ...conditions, [item.id]: e.target.value as ItemCondition | '' })}
              options={[{ value: '', label: t('admin.choose') },
                ...CONDITIONS.map((c) => ({ value: c, label: t(`admin.returns.conditionHelp.${c}`) }))]} />
            <TextField label={t('admin.returns.inspectionNote')} maxLength={300} value={notes[item.id] ?? ''}
              required={conditions[item.id] === 'REFUSED'}
              error={missing[item.id] === 'note' ? t('admin.returns.refuseNote') : undefined}
              onChange={(e) => setNotes({ ...notes, [item.id]: e.target.value })} />
          </fieldset>
        ))}
      </form>
    </Dialog>
  );
}

function RefundDialog({ view, onClose }: { view: AdminReturn; onClose: () => void }) {
  const { t } = useTranslation();
  const action = useReturnAction(view.returnNumber);
  const [lines, setLines] = useState<Record<number, RefundLine>>(() =>
    Object.fromEntries(view.items.map((item) => [item.id, { amount: item.suggestedRefund.toFixed(2), note: '' }])));
  const [problems, setProblems] = useState<RefundProblem[]>([]);
  const [formError, setFormError] = useState<string | null>(null);
  const checked = checkRefund(view.items, lines);
  const total = Math.round((checked.total + view.deliveryRefund) * 100) / 100;
  const problem = (id: number) => problems.find((p) => p.id === id)?.kind;

  const submit = async () => {
    setProblems(checked.problems);
    if (checked.problems.length > 0) return;
    if (total > view.orderRefundable) return setFormError(t('admin.returns.overRefundable', { amount: formatMoney(view.orderRefundable) }));
    setFormError(null);
    try {
      await action.mutateAsync({ kind: 'refund', items: checked.refunds });
      toast.success(t('admin.returns.refundedToast', { amount: formatMoney(total) }));
      onClose();
    } catch (e) {
      setFormError(returnErrorMessage(t, e));
    }
  };

  return (
    <Dialog open onClose={onClose} title={t('admin.returns.refundTitle', { number: view.returnNumber })}
      description={t('admin.returns.refundIntro')}
      footer={<DialogButtons onClose={onClose} busy={action.isPending}
        submit={t('admin.returns.confirmRefund', { amount: formatMoney(total) })} form="return-refund-form" />}>
      <form id="return-refund-form" noValidate className="grid gap-4" onSubmit={(event) => { event.preventDefault(); void submit(); }}>
        <FormAlert message={formError} />
        {view.items.map((item) => (
          <fieldset key={item.id} className="grid gap-3 rounded-card border border-line p-3">
            <legend className="px-1 text-sm font-semibold">
              {item.quantity} × {item.brand} {item.name} · {item.size}
            </legend>
            {item.condition === 'REFUSED' ? (
              <p className="text-sm text-steel">{t('admin.returns.refusedNoRefund')}</p>
            ) : (
              <div className="grid gap-3 sm:grid-cols-2">
                <TextField label={t('admin.returns.amount')} inputMode="decimal" required
                  hint={t('admin.returns.paidHint', { amount: formatMoney(item.maxRefund) })}
                  value={lines[item.id]?.amount ?? ''}
                  error={problem(item.id) === 'amount' ? t('admin.returns.amountInvalid')
                    : problem(item.id) === 'tooMuch' ? t('admin.returns.amountTooMuch', { amount: formatMoney(item.maxRefund) }) : undefined}
                  onChange={(e) => setLines({ ...lines, [item.id]: { amount: e.target.value, note: lines[item.id]?.note ?? '' } })} />
                <TextField label={t('admin.returns.refundNote')} maxLength={300} value={lines[item.id]?.note ?? ''}
                  error={problem(item.id) === 'note' ? t('admin.returns.noteNeeded') : undefined}
                  onChange={(e) => setLines({ ...lines, [item.id]: { amount: lines[item.id]?.amount ?? '', note: e.target.value } })} />
              </div>
            )}
          </fieldset>
        ))}
        <dl className="grid gap-1 text-sm">
          {view.deliveryRefund > 0 && <Line label={t('admin.returns.deliveryRefund')} value={formatMoney(view.deliveryRefund)} />}
          <Line label={t('admin.returns.refundTotal')} value={formatMoney(total)} strong />
        </dl>
        <p className="text-sm text-steel">{t('admin.returns.refundSplit')}</p>
      </form>
    </Dialog>
  );
}
