import { useState } from 'react';
import { Link, useParams, useSearchParams } from 'react-router';
import { useTranslation } from 'react-i18next';
import { ArrowLeft, Ban, RotateCcw, Search, Users } from 'lucide-react';
import { Badge, type BadgeTone } from '@/components/ui/Badge';
import { Button } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { SelectField, TextAreaField, TextField } from '@/components/ui/Field';
import { EmptyState, Skeleton } from '@/components/ui/States';
import { toast } from '@/components/ui/toast-store';
import { AdminPageHeader, FormAlert, LoadError, Pagination, Panel } from '@/features/admin/components';
import { formatDateTime } from '@/features/admin/format';
import { orderErrorMessage, orderTone, paymentTone } from '@/features/admin/orders/options';
import type { OrderStatus, PaymentStatus } from '@/features/admin/orders/types';
import { CustomerRewards } from '@/features/admin/people/CustomerRewards';
import { useCustomer, useCustomerAction, useCustomers } from '@/features/admin/people/queries';
import type { CustomerStatus, CustomerView } from '@/features/admin/people/types';
import { formatMoney } from '@/features/admin/products/options';

const STATUSES: readonly CustomerStatus[] = ['ACTIVE', 'SUSPENDED', 'DISABLED', 'DELETED'];
const TONES: Record<CustomerStatus, BadgeTone> = { ACTIVE: 'success', SUSPENDED: 'sale', DISABLED: 'dark', DELETED: 'neutral' };

/** A deleted account keeps no name (D113): it shows as "Deleted account". */
function fullName(t: (key: 'admin.customers.deletedName') => string, person: { firstName: string; lastName: string }) {
  const name = `${person.firstName} ${person.lastName}`.trim();
  return name || t('admin.customers.deletedName');
}

export function CustomersPage() {
  const { t } = useTranslation();
  const [params, setParams] = useSearchParams();
  const filters = { q: params.get('q') ?? '', status: params.get('status') ?? '', page: Math.max(1, Number(params.get('page')) || 1) };
  const [draft, setDraft] = useState(filters);
  const customers = useCustomers(filters);
  const apply = (next: Partial<typeof filters>) => {
    const merged = { ...filters, ...next, page: next.page ?? 1 };
    const out: Record<string, string> = {};
    if (merged.q) out.q = merged.q;
    if (merged.status) out.status = merged.status;
    if (merged.page > 1) out.page = String(merged.page);
    setParams(out);
  };

  return (
    <div className="grid gap-6 [&>*]:min-w-0">
      <AdminPageHeader title={t('admin.customers.title')} description={t('admin.customers.intro')} />
      <Panel>
        <form role="search" className="flex flex-wrap items-end gap-3 border-b border-line p-4"
          onSubmit={(event) => {
            event.preventDefault();
            apply({ q: draft.q.trim(), status: draft.status });
          }}>
          <div className="min-w-56 flex-1">
            <TextField label={t('admin.customers.search')} type="search" value={draft.q}
              onChange={(e) => setDraft({ ...draft, q: e.target.value })} />
          </div>
          <div className="w-48">
            <SelectField label={t('admin.status')} value={draft.status} onChange={(e) => setDraft({ ...draft, status: e.target.value })}
              options={[{ value: '', label: t('admin.customers.allStatuses') },
                ...STATUSES.map((s) => ({ value: s, label: t(`admin.customerStatus.${s}`) }))]} />
          </div>
          <Button type="submit" variant="secondary" icon={<Search className="size-4" aria-hidden="true" />}>{t('admin.search')}</Button>
        </form>
        {customers.isPending ? (
          <div aria-busy="true" className="grid gap-2 p-4">
            {[0, 1, 2, 3].map((n) => <Skeleton key={n} className="h-14 w-full" />)}
          </div>
        ) : customers.isError ? (
          <LoadError error={customers.error} onRetry={() => void customers.refetch()} />
        ) : customers.data.items.length === 0 ? (
          <EmptyState icon={<Users className="size-8" aria-hidden="true" />}
            title={filters.q || filters.status ? t('admin.customers.noMatch') : t('admin.customers.empty')} />
        ) : (
          <div className="overflow-x-auto">
            <table className="w-full min-w-[52rem] text-left text-sm">
              <caption className="sr-only">{t('admin.customers.title')}</caption>
              <thead className="border-b border-line text-steel">
                <tr>
                  <th scope="col" className="px-4 py-3 font-semibold">{t('admin.customers.name')}</th>
                  <th scope="col" className="px-3 py-3 font-semibold">{t('admin.status')}</th>
                  <th scope="col" className="px-3 py-3 text-right font-semibold">{t('admin.customers.orders')}</th>
                  <th scope="col" className="px-3 py-3 text-right font-semibold">{t('admin.customers.spent')}</th>
                  <th scope="col" className="px-4 py-3 font-semibold">{t('admin.customers.joined')}</th>
                </tr>
              </thead>
              <tbody>
                {customers.data.items.map((row) => (
                  <tr key={row.id} className="border-b border-line last:border-0">
                    <td className="px-4 py-3">
                      <Link to={`/admin/customers/${row.id}`} className="font-semibold hover:underline">{fullName(t, row)}</Link>
                      <p className="text-steel">{row.email}{!row.emailVerified && ` · ${t('admin.customers.unverified')}`}</p>
                    </td>
                    <td className="px-3 py-3"><Badge tone={TONES[row.status]}>{t(`admin.customerStatus.${row.status}`)}</Badge></td>
                    <td className="px-3 py-3 text-right tabular-nums">{row.orders}</td>
                    <td className="px-3 py-3 text-right tabular-nums">{formatMoney(row.spent)}</td>
                    <td className="px-4 py-3 text-steel">{formatDateTime(row.createdAt)}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </Panel>
      {customers.data && (
        <Pagination page={customers.data.page} pageSize={customers.data.pageSize} total={customers.data.total} onPage={(p) => apply({ page: p })} />
      )}
    </div>
  );
}

export function CustomerDetailPage() {
  const { t } = useTranslation();
  const { id = '' } = useParams();
  const customer = useCustomer(id);
  return (
    <div className="grid gap-6 [&>*]:min-w-0">
      <Link to="/admin/customers" className="inline-flex items-center gap-1 justify-self-start text-sm font-semibold hover:underline">
        <ArrowLeft className="size-4" aria-hidden="true" />
        {t('admin.customers.back')}
      </Link>
      {customer.isPending ? (
        <div aria-busy="true" className="grid gap-4"><Skeleton className="h-10 w-72" /><Skeleton className="h-64 w-full" /></div>
      ) : customer.isError ? (
        <LoadError error={customer.error} onRetry={() => void customer.refetch()} />
      ) : (
        <Customer view={customer.data} />
      )}
    </div>
  );
}

function Customer({ view }: { view: CustomerView }) {
  const { t } = useTranslation();
  const action = useCustomerAction(view.id);
  const [suspending, setSuspending] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const reinstate = () => {
    setError(null);
    action.mutate({ kind: 'reinstate' }, {
      onSuccess: () => toast.success(t('admin.customers.reinstated', { name: view.firstName })),
      onError: (e) => setError(orderErrorMessage(t, e)),
    });
  };

  return (
    <>
      <AdminPageHeader title={fullName(t, view)} description={view.status === 'DELETED' ? t('admin.customers.deletedBody') : view.email}
        actions={view.status === 'ACTIVE' ? (
          <Button variant="secondary" icon={<Ban className="size-4" aria-hidden="true" />} onClick={() => setSuspending(true)}>
            {t('admin.customers.suspend')}
          </Button>
        ) : view.status === 'SUSPENDED' ? (
          <Button variant="secondary" loading={action.isPending} icon={<RotateCcw className="size-4" aria-hidden="true" />} onClick={reinstate}>
            {t('admin.customers.reinstate')}
          </Button>
        ) : undefined} />
      <FormAlert message={error} />
      {view.status !== 'ACTIVE' && (
        <p role="status" className="rounded-card border border-brick bg-brick-soft p-4 text-sm">
          <strong>{t(`admin.customerStatus.${view.status}`)}</strong>
          {view.statusChangedAt && ` · ${formatDateTime(view.statusChangedAt)}`}
          {view.statusReason && <> — {view.statusReason}</>}
        </p>
      )}

      <ul className="grid grid-cols-2 gap-4 lg:grid-cols-4">
        <Fact label={t('admin.customers.orders')} value={String(view.orders)} />
        <Fact label={t('admin.customers.spent')} value={formatMoney(view.spent)} />
        <Fact label={t('admin.customers.refunded')} value={formatMoney(view.refunded)} />
        <Fact label={t('admin.customers.lastSignIn')} value={view.lastLoginAt ? formatDateTime(view.lastLoginAt) : t('admin.customers.never')} />
      </ul>

      <div className="grid gap-6 lg:grid-cols-[minmax(0,2fr)_minmax(0,1fr)] [&>*]:min-w-0">
        <div className="grid content-start gap-6 [&>*]:min-w-0">
          <Panel>
            <h2 className="px-4 pt-4 font-display text-lg font-bold">{t('admin.customers.recentOrders')}</h2>
            {view.recentOrders.length === 0 ? (
              <p className="p-4 text-sm text-steel">{t('admin.customers.noOrders')}</p>
            ) : (
              <ul className="grid">
                {view.recentOrders.map((order) => (
                  <li key={order.orderNumber} className="flex flex-wrap items-center justify-between gap-2 border-b border-line px-4 py-3 text-sm last:border-0">
                    <span>
                      {view.canSeeOrders
                        ? <Link to={`/admin/orders/${order.orderNumber}`} className="font-mono font-semibold hover:underline">{order.orderNumber}</Link>
                        : <span className="font-mono font-semibold">{order.orderNumber}</span>}
                      <span className="block text-steel">{formatDateTime(order.createdAt)}</span>
                    </span>
                    <span className="flex flex-wrap items-center gap-2">
                      <Badge tone={orderTone(order.status as OrderStatus)}>{t(`orders.status.${order.status as OrderStatus}`)}</Badge>
                      <Badge tone={paymentTone(order.paymentStatus as PaymentStatus)}>{t(`orders.payment.${order.paymentStatus as PaymentStatus}`)}</Badge>
                      <span className="font-semibold tabular-nums">{formatMoney(order.total)}</span>
                    </span>
                  </li>
                ))}
              </ul>
            )}
          </Panel>
          <Panel className="grid gap-3 p-4">
            <h2 className="font-display text-lg font-bold">{t('admin.customers.addresses')}</h2>
            {view.addresses.length === 0 ? (
              <p className="text-sm text-steel">{t('admin.customers.noAddresses')}</p>
            ) : (
              <ul className="grid gap-4 text-sm sm:grid-cols-2">
                {view.addresses.map((address, index) => (
                  <li key={index}>
                    <p className="font-semibold">{address.name}{address.isDefault && <span className="ml-2 font-normal text-steel">({t('admin.customers.default')})</span>}</p>
                    <address className="not-italic">{address.lines.map((line) => <span key={line} className="block">{line}</span>)}</address>
                    {address.phone && <p>{address.phone}</p>}
                  </li>
                ))}
              </ul>
            )}
          </Panel>
        </div>
        <div className="grid content-start gap-6 [&>*]:min-w-0">
          <Panel className="grid gap-1 p-4 text-sm">
            <h2 className="font-display text-lg font-bold">{t('admin.customers.account')}</h2>
            <p>{view.email} · {view.emailVerified ? t('admin.customers.verified') : t('admin.customers.unverified')}</p>
            {view.phone && <p>{view.phone}</p>}
            <p className="text-steel">{t('admin.customers.joinedOn', { when: formatDateTime(view.createdAt) })}</p>
          </Panel>
          <CustomerRewards id={view.id} name={fullName(t, view)} />
          <CustomerNotes view={view} />
        </div>
      </div>
      {suspending && <SuspendDialog view={view} onClose={() => setSuspending(false)} />}
    </>
  );
}

function Fact({ label, value }: { label: string; value: string }) {
  return (
    <li className="rounded-card border border-line bg-paper p-4">
      <p className="font-display text-xl font-extrabold tabular-nums">{value}</p>
      <p className="text-sm text-steel">{label}</p>
    </li>
  );
}

function CustomerNotes({ view }: { view: CustomerView }) {
  const { t } = useTranslation();
  const action = useCustomerAction(view.id);
  const [body, setBody] = useState('');
  const [error, setError] = useState<string | undefined>();
  return (
    <Panel className="grid gap-3 p-4">
      <h2 className="font-display text-lg font-bold">{t('admin.customers.notes')}</h2>
      <p className="text-sm text-steel">{t('admin.customers.notesHint')}</p>
      {view.notes.length > 0 && (
        <ul className="grid gap-3 text-sm">
          {view.notes.map((note) => (
            <li key={note.id} className="border-l-2 border-line pl-3">
              <p className="whitespace-pre-line">{note.body}</p>
              <p className="text-steel">{note.author ?? '—'} · {formatDateTime(note.createdAt)}</p>
            </li>
          ))}
        </ul>
      )}
      <form noValidate className="grid gap-3" onSubmit={(event) => {
        event.preventDefault();
        if (!body.trim()) {
          setError(t('admin.orders.noteRequired'));
          return;
        }
        setError(undefined);
        action.mutate({ kind: 'note', body: body.trim() }, {
          onSuccess: () => {
            setBody('');
            toast.success(t('admin.orders.noteAdded'));
          },
          onError: (e) => setError(orderErrorMessage(t, e)),
        });
      }}>
        <TextAreaField label={t('admin.orders.addNote')} rows={3} maxLength={1000} value={body} error={error}
          onChange={(e) => setBody(e.target.value)} />
        <Button type="submit" variant="secondary" loading={action.isPending} className="justify-self-start">{t('admin.orders.saveNote')}</Button>
      </form>
    </Panel>
  );
}

function SuspendDialog({ view, onClose }: { view: CustomerView; onClose: () => void }) {
  const { t } = useTranslation();
  const action = useCustomerAction(view.id);
  const [reason, setReason] = useState('');
  const [error, setError] = useState<string | undefined>();
  const [formError, setFormError] = useState<string | null>(null);
  const submit = () => {
    const text = reason.trim();
    if (text.length < 3) {
      setError(t('admin.customers.reasonRequired'));
      return;
    }
    setError(undefined);
    setFormError(null);
    action.mutate({ kind: 'suspend', reason: text }, {
      onSuccess: () => {
        toast.success(t('admin.customers.suspended', { name: view.firstName }));
        onClose();
      },
      onError: (e) => setFormError(orderErrorMessage(t, e)),
    });
  };
  return (
    <Dialog open onClose={onClose} title={t('admin.customers.suspendTitle', { name: `${view.firstName} ${view.lastName}` })}
      description={t('admin.customers.suspendBody')}
      footer={
        <div className="flex flex-wrap justify-end gap-3">
          <Button variant="ghost" onClick={onClose}>{t('common.cancel')}</Button>
          <Button type="submit" form="suspend-form" loading={action.isPending}>{t('admin.customers.suspend')}</Button>
        </div>
      }>
      <form id="suspend-form" noValidate className="grid gap-4" onSubmit={(event) => { event.preventDefault(); submit(); }}>
        <FormAlert message={formError} />
        <TextAreaField label={t('admin.customers.reason')} required rows={3} maxLength={300} value={reason} error={error}
          hint={t('admin.customers.reasonHint')} onChange={(e) => setReason(e.target.value)} />
      </form>
    </Dialog>
  );
}
