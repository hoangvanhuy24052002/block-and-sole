import { useState } from 'react';
import { Link, useParams, useSearchParams } from 'react-router';
import { useTranslation } from 'react-i18next';
import { ArrowLeft, Clock, Inbox, LifeBuoy, MessageSquare, Search, UserCheck } from 'lucide-react';
import { Badge, type BadgeTone } from '@/components/ui/Badge';
import { Button } from '@/components/ui/Button';
import { Checkbox, SelectField, TextAreaField, TextField } from '@/components/ui/Field';
import { EmptyState, Skeleton } from '@/components/ui/States';
import { toast } from '@/components/ui/toast-store';
import { cn } from '@/lib/cn';
import { AdminPageHeader, FormAlert, LoadError, Pagination, Panel, StatCard } from '@/features/admin/components';
import { formatDateTime } from '@/features/admin/format';
import { hasPermission } from '@/features/admin/nav';
import { useSession } from '@/features/auth/queries';
import { actionErrorMessage } from '@/features/admin/inventory/options';
import { useAdminTicket, useAdminTickets, useStaffReply, useSupportCounts, useUpdateTicket } from '@/features/admin/support/queries';
import type { AdminTicket, SupportFilters, TicketUpdate } from '@/features/admin/support/types';
import { AttachmentPicker, TicketStatusBadge, TicketThread } from '@/features/support/components';
import { useContactOptions } from '@/features/support/queries';
import { CATEGORIES, PRIORITIES, STATUSES, type Priority, type TicketStatus } from '@/features/support/types';

const TABS = ['ACTIVE', 'OPEN', 'WAITING_ON_US', 'WAITING_ON_CUSTOMER', 'RESOLVED', 'CLOSED', ''] as const;
const PRIORITY_TONE: Record<Priority, BadgeTone> = { LOW: 'neutral', NORMAL: 'neutral', HIGH: 'accent', URGENT: 'sale' };

/** /admin/support: the support inbox. Active tickets first, most urgent on top (D96–D98). */
export function SupportInboxPage() {
  const { t } = useTranslation();
  const [params, setParams] = useSearchParams();
  const filters: SupportFilters = {
    status: params.get('status') ?? 'ACTIVE',
    category: params.get('category') ?? '',
    priority: params.get('priority') ?? '',
    storeId: params.get('storeId') ?? '',
    assigned: params.get('assigned') ?? '',
    q: params.get('q') ?? '',
    page: Math.max(1, Number(params.get('page')) || 1),
  };
  const [q, setQ] = useState(filters.q);
  const list = useAdminTickets(filters);
  const counts = useSupportCounts();
  const options = useContactOptions();

  const apply = (next: Partial<SupportFilters>) => {
    const merged = { ...filters, ...next, page: next.page ?? 1 };
    const out: Record<string, string> = {};
    if (merged.status !== 'ACTIVE') out.status = merged.status;
    for (const key of ['category', 'priority', 'storeId', 'assigned', 'q'] as const) if (merged[key]) out[key] = merged[key];
    if (merged.page > 1) out.page = String(merged.page);
    setParams(out);
  };
  const c = counts.data;
  const tabCount = (tab: (typeof TABS)[number]) => {
    if (!c) return null;
    switch (tab) {
      case 'ACTIVE': return c.open + c.waitingOnUs + c.waitingOnCustomer;
      case 'OPEN': return c.open;
      case 'WAITING_ON_US': return c.waitingOnUs;
      case 'WAITING_ON_CUSTOMER': return c.waitingOnCustomer;
      case 'RESOLVED': return c.resolved;
      case 'CLOSED': return c.closed;
      default: return null;
    }
  };

  return (
    <div className="grid gap-6 [&>*]:min-w-0">
      <AdminPageHeader title={t('admin.support.title')} description={t('admin.support.intro')} />

      <section aria-labelledby="support-queue">
        <h2 id="support-queue" className="sr-only">{t('admin.support.queue')}</h2>
        {counts.isPending ? (
          <div className="grid grid-cols-2 gap-4 lg:grid-cols-3" aria-busy="true">{[0, 1, 2].map((n) => <Skeleton key={n} className="h-28 w-full" />)}</div>
        ) : counts.isError || !c ? (
          <LoadError error={counts.error} onRetry={() => void counts.refetch()} />
        ) : (
          <ul className="grid grid-cols-2 gap-4 lg:grid-cols-3">
            <StatCard tone="amber" icon={<Inbox className="size-5" aria-hidden="true" />} value={c.open} label={t('admin.support.newTickets')}
              action={c.open > 0 ? { label: t('admin.orders.showThem'), onClick: () => apply({ status: 'OPEN' }) } : undefined} />
            <StatCard tone="brick" icon={<MessageSquare className="size-5" aria-hidden="true" />} value={c.waitingOnUs} label={t('admin.support.needReply')}
              action={c.waitingOnUs > 0 ? { label: t('admin.orders.showThem'), onClick: () => apply({ status: 'WAITING_ON_US' }) } : undefined} />
            <StatCard tone="sky" icon={<Clock className="size-5" aria-hidden="true" />} value={c.waitingOnCustomer} label={t('admin.support.waitingCustomer')}
              action={c.waitingOnCustomer > 0 ? { label: t('admin.orders.showThem'), onClick: () => apply({ status: 'WAITING_ON_CUSTOMER' }) } : undefined} />
          </ul>
        )}
      </section>

      <Panel>
        <nav aria-label={t('admin.support.tabs')} className="flex gap-1 overflow-x-auto border-b border-line px-2">
          {TABS.map((tab) => {
            const n = tabCount(tab);
            return (
              <button key={tab || 'all'} type="button" aria-current={filters.status === tab ? 'page' : undefined}
                onClick={() => apply({ status: tab })}
                className={cn('whitespace-nowrap border-b-2 px-3 py-3 text-sm font-semibold',
                  filters.status === tab ? 'border-ink text-ink' : 'border-transparent text-steel hover:text-ink')}>
                {tab === 'ACTIVE' ? t('admin.support.active') : tab ? t(`support.staffStatus.${tab}`) : t('admin.support.all')}
                {n !== null && <span className="ml-1.5 tabular-nums text-steel">{n}</span>}
              </button>
            );
          })}
        </nav>
        <form role="search" className="grid gap-3 border-b border-line p-4 sm:grid-cols-2 lg:grid-cols-[2fr_1fr_1fr_1fr_1fr_auto] lg:items-end"
          onSubmit={(ev) => { ev.preventDefault(); apply({ q: q.trim() }); }}>
          <TextField label={t('admin.support.search')} type="search" value={q} maxLength={100} onChange={(ev) => setQ(ev.target.value)} />
          <SelectField label={t('admin.support.category')} value={filters.category} onChange={(ev) => apply({ category: ev.target.value })}
            options={[{ value: '', label: t('admin.support.any') }, ...CATEGORIES.map((v) => ({ value: v, label: t(`support.categories.${v}`) }))]} />
          <SelectField label={t('admin.support.priority')} value={filters.priority} onChange={(ev) => apply({ priority: ev.target.value })}
            options={[{ value: '', label: t('admin.support.any') }, ...PRIORITIES.map((v) => ({ value: v, label: t(`admin.support.priorities.${v}`) }))]} />
          <SelectField label={t('admin.support.store')} value={filters.storeId} onChange={(ev) => apply({ storeId: ev.target.value })}
            options={[{ value: '', label: t('admin.support.any') }, ...(options.data?.stores ?? []).map((s) => ({ value: String(s.id), label: s.name }))]} />
          <SelectField label={t('admin.support.assigned')} value={filters.assigned} onChange={(ev) => apply({ assigned: ev.target.value })}
            options={[{ value: '', label: t('admin.support.anyone') }, { value: 'me', label: t('admin.support.me') }, { value: 'none', label: t('admin.support.nobody') }]} />
          <Button type="submit" variant="secondary" icon={<Search className="size-4" aria-hidden="true" />}>{t('admin.search')}</Button>
        </form>

        {list.isPending ? (
          <div aria-busy="true" className="grid gap-2 p-4">{[0, 1, 2].map((n) => <Skeleton key={n} className="h-14 w-full" />)}</div>
        ) : list.isError ? (
          <LoadError error={list.error} onRetry={() => void list.refetch()} />
        ) : list.data.items.length === 0 ? (
          <EmptyState icon={<LifeBuoy className="size-8" aria-hidden="true" />} title={t('admin.support.empty')} />
        ) : (
          <>
            <div className="overflow-x-auto" tabIndex={0} role="region" aria-label={t('admin.support.title')}>
              <table className="w-full min-w-[56rem] text-left text-sm">
                <caption className="sr-only">{t('admin.support.title')}</caption>
                <thead className="border-b border-line text-steel">
                  <tr>
                    <th scope="col" className="px-4 py-3 font-semibold">{t('admin.support.ticket')}</th>
                    <th scope="col" className="px-3 py-3 font-semibold">{t('admin.orders.customer')}</th>
                    <th scope="col" className="px-3 py-3 font-semibold">{t('admin.support.priority')}</th>
                    <th scope="col" className="px-3 py-3 font-semibold">{t('admin.status')}</th>
                    <th scope="col" className="px-3 py-3 font-semibold">{t('admin.support.assigned')}</th>
                    <th scope="col" className="px-4 py-3 font-semibold">{t('admin.support.lastMessage')}</th>
                  </tr>
                </thead>
                <tbody>
                  {list.data.items.map((row) => (
                    <tr key={row.number} className="border-b border-line last:border-0">
                      <td className="px-4 py-3">
                        <Link to={`/admin/support/${row.number}`} className="font-semibold hover:underline">{row.subject}</Link>
                        <p className="text-steel">
                          <span className="font-mono">{row.number}</span> · {t(`support.categories.${row.category}`)}
                          {row.store && <> · {row.store.name}</>}
                        </p>
                      </td>
                      <td className="px-3 py-3">
                        <p className="font-semibold">{row.customerName}{row.guest && <span className="ml-2 font-normal text-steel">({t('admin.orders.guest')})</span>}</p>
                        <p className="text-steel">{row.email}</p>
                      </td>
                      <td className="px-3 py-3"><Badge tone={PRIORITY_TONE[row.priority]}>{t(`admin.support.priorities.${row.priority}`)}</Badge></td>
                      <td className="px-3 py-3"><TicketStatusBadge status={row.status} staff /></td>
                      <td className="px-3 py-3">{row.assignee?.name ?? <span className="text-steel">{t('admin.support.nobody')}</span>}</td>
                      <td className="px-4 py-3 text-steel">{formatDateTime(row.lastMessageAt)}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
            <Pagination page={list.data.page} pageSize={list.data.pageSize} total={list.data.total} onPage={(page) => apply({ page })} />
          </>
        )}
      </Panel>
    </div>
  );
}

/** /admin/support/:number: the conversation, internal notes, reply, and ticket settings with history. */
export function SupportTicketAdminPage() {
  const { t } = useTranslation();
  const { number = '' } = useParams();
  const ticket = useAdminTicket(number);
  return (
    <div className="grid gap-6 [&>*]:min-w-0">
      <Link to="/admin/support" className="inline-flex items-center gap-1 text-sm font-semibold hover:underline">
        <ArrowLeft className="size-4" aria-hidden="true" />{t('admin.support.back')}
      </Link>
      {ticket.isPending ? (
        <Skeleton className="h-96 w-full" />
      ) : ticket.isError ? (
        <LoadError error={ticket.error} onRetry={() => void ticket.refetch()} />
      ) : (
        <TicketDetail ticket={ticket.data} />
      )}
    </div>
  );
}

function TicketDetail({ ticket }: { ticket: AdminTicket }) {
  const { t } = useTranslation();
  const options = useContactOptions();
  const user = useSession().data?.user;
  const labels: Record<string, string> = {};
  for (const st of STATUSES) labels[`STATUS:${st}`] = t(`support.staffStatus.${st}`);
  for (const p of PRIORITIES) labels[`PRIORITY:${p}`] = t(`admin.support.priorities.${p}`);
  const none = t('admin.support.none');
  return (
    <>
      <AdminPageHeader title={ticket.subject}
        description={`${ticket.number} · ${t(`support.categories.${ticket.category}`)} · ${t('admin.support.openedAt', { date: formatDateTime(ticket.createdAt) })}`} />
      <div className="grid gap-6 lg:grid-cols-[minmax(0,1fr)_20rem]">
        <div className="grid content-start gap-6">
          <Panel className="p-5">
            <h2 className="sr-only">{t('support.conversation')}</h2>
            <TicketThread messages={ticket.messages} customerName={ticket.customerName} formatTime={formatDateTime}
              attachmentPath={(a) => `/admin/support/tickets/${encodeURIComponent(ticket.number)}/attachments/${a.id}`} />
          </Panel>
          <StaffReplyForm ticket={ticket} maxFiles={options.data?.maxFiles ?? 3} maxMb={options.data?.maxFileMegabytes ?? 5} />
        </div>
        <div className="grid content-start gap-6">
          <Panel className="grid gap-2 p-5 text-sm">
            <h2 className="text-base font-bold">{t('admin.orders.customer')}</h2>
            <p className="font-semibold">{ticket.customerName}{ticket.guest && <span className="ml-2 font-normal text-steel">({t('admin.orders.guest')})</span>}</p>
            <p className="break-all text-steel">{ticket.email}</p>
            {ticket.customerId != null && hasPermission(user, 'customer.manage') && (
              <Link to={`/admin/customers/${ticket.customerId}`} className="font-semibold hover:underline">{t('admin.support.customerRecord')}</Link>
            )}
            {ticket.orderNumber && (hasPermission(user, 'order.view') || hasPermission(user, 'pickup.manage')) && (
              <Link to={`/admin/orders/${ticket.orderNumber}`} className="font-semibold hover:underline">{t('admin.support.order', { number: ticket.orderNumber })}</Link>
            )}
          </Panel>
          <SettingsForm key={ticket.number} ticket={ticket} />
          <Panel className="p-5">
            <h2 className="text-base font-bold">{t('admin.support.history')}</h2>
            <ol className="mt-3 grid gap-3 text-sm">
              {ticket.history.map((h, i) => (
                <li key={`${h.at}-${i}`} className="border-l-2 border-line pl-3">
                  <p>{t(`admin.support.events.${h.event}`, {
                    from: eventValue(labels, h.event, h.from, none), to: eventValue(labels, h.event, h.to, none), by: h.by ?? t('admin.support.system'),
                  })}</p>
                  <p className="text-xs text-steel">{formatDateTime(h.at)}</p>
                </li>
              ))}
            </ol>
          </Panel>
        </div>
      </div>
    </>
  );
}

/** Status and priority codes in the history read as words; names (staff, stores) stay as they are. */
function eventValue(labels: Record<string, string>, event: string, value: string | undefined, none: string): string {
  if (!value) return none;
  if (event === 'STATUS' || event === 'PRIORITY') return labels[`${event}:${value}`] ?? value;
  return value;
}

function StaffReplyForm({ ticket, maxFiles, maxMb }: { ticket: AdminTicket; maxFiles: number; maxMb: number }) {
  const { t } = useTranslation();
  const reply = useStaffReply(ticket.number);
  const [message, setMessage] = useState('');
  const [internal, setInternal] = useState(false);
  const [files, setFiles] = useState<File[]>([]);
  const [error, setError] = useState<string | null>(null);
  const closed = ticket.status === 'CLOSED';
  return (
    <Panel className={cn('p-5', internal && 'bg-curb/10')}>
      <form noValidate className="grid gap-4" aria-labelledby="staff-reply"
        onSubmit={(ev) => {
          ev.preventDefault();
          const text = message.trim();
          if (!text) { setError(t('support.messageRequired')); return; }
          if (/[<>]/.test(text)) { setError(t('support.plainText')); return; }
          setError(null);
          // Files picked for a reply are hidden while a note is written: they stay for the reply.
          reply.mutate({ message: text, internal, files: internal ? [] : files }, {
            onSuccess: () => {
              toast.success(internal ? t('admin.support.noteAdded') : t('admin.support.replySent'));
              setMessage(''); if (!internal) setFiles([]); setInternal(false);
            },
            onError: (err) => setError(actionErrorMessage(t, err)),
          });
        }}>
        <h2 id="staff-reply" className="text-lg font-bold">{internal ? t('admin.support.addNote') : t('admin.support.reply')}</h2>
        {closed && !internal && <p className="text-sm text-steel">{t('admin.support.closedReply')}</p>}
        <FormAlert message={error} />
        <TextAreaField label={internal ? t('admin.support.noteLabel') : t('admin.support.replyLabel', { name: ticket.customerName })}
          hint={internal ? t('admin.support.noteHint') : t('admin.support.replyHint')} rows={6} maxLength={5000}
          value={message} onChange={(ev) => setMessage(ev.target.value)} />
        <Checkbox label={t('admin.support.internalLabel')} checked={internal} onChange={(ev) => setInternal(ev.target.checked)} />
        {!internal && <AttachmentPicker files={files} onChange={setFiles} max={maxFiles} maxMb={maxMb} />}
        <div className="flex justify-end">
          <Button type="submit" loading={reply.isPending}>{internal ? t('admin.support.saveNote') : t('admin.support.sendReply')}</Button>
        </div>
      </form>
    </Panel>
  );
}

interface SettingsEdits { status?: TicketStatus; priority?: Priority; assignee?: string; store?: string }

/** Keeps what was chosen here when a reply is sent first; the other fields follow the ticket (I49). */
function SettingsForm({ ticket }: { ticket: AdminTicket }) {
  const { t } = useTranslation();
  const update = useUpdateTicket(ticket.number);
  const [edits, setEdits] = useState<SettingsEdits>({});
  const choose = (change: SettingsEdits) => setEdits((all) => ({ ...all, ...change }));
  const status = edits.status ?? ticket.status;
  const priority = edits.priority ?? ticket.priority;
  const assignee = edits.assignee ?? (ticket.assignee ? String(ticket.assignee.id) : '');
  const store = edits.store ?? (ticket.store ? String(ticket.store.id) : '');
  const [error, setError] = useState<string | null>(null);
  const changed = status !== ticket.status || priority !== ticket.priority
    || assignee !== (ticket.assignee ? String(ticket.assignee.id) : '') || store !== (ticket.store ? String(ticket.store.id) : '');
  return (
    <Panel className="p-5">
      <form noValidate className="grid gap-4" aria-labelledby="ticket-settings"
        onSubmit={(ev) => {
          ev.preventDefault();
          const body: TicketUpdate = { version: ticket.version };
          if (status !== ticket.status) body.status = status;
          if (priority !== ticket.priority) body.priority = priority;
          if (assignee !== (ticket.assignee ? String(ticket.assignee.id) : '')) body.assignedTo = assignee ? Number(assignee) : 0;
          if (store !== (ticket.store ? String(ticket.store.id) : '')) body.storeId = store ? Number(store) : 0;
          setError(null);
          update.mutate(body, {
            onSuccess: () => { setEdits({}); toast.success(t('admin.support.updated')); },
            onError: (err) => setError(actionErrorMessage(t, err)),
          });
        }}>
        <h2 id="ticket-settings" className="flex items-center gap-2 text-base font-bold">
          <UserCheck className="size-4" aria-hidden="true" />{t('admin.support.settings')}
        </h2>
        <FormAlert message={error} />
        <SelectField label={t('admin.status')} value={status} onChange={(ev) => choose({ status: ev.target.value as TicketStatus })}
          options={STATUSES.map((s) => ({ value: s, label: t(`support.staffStatus.${s}`) }))} />
        <SelectField label={t('admin.support.priority')} value={priority} onChange={(ev) => choose({ priority: ev.target.value as Priority })}
          options={PRIORITIES.map((p) => ({ value: p, label: t(`admin.support.priorities.${p}`) }))} />
        <SelectField label={t('admin.support.assigned')} value={assignee} onChange={(ev) => choose({ assignee: ev.target.value })}
          options={[{ value: '', label: t('admin.support.nobody') }, ...ticket.staff.map((s) => ({ value: String(s.id), label: s.name }))]} />
        <SelectField label={t('admin.support.store')} value={store} onChange={(ev) => choose({ store: ev.target.value })}
          options={[{ value: '', label: t('admin.support.noStore') }, ...ticket.stores.map((s) => ({ value: String(s.id), label: `${s.name}, ${s.city}` }))]} />
        {status === 'RESOLVED' && ticket.status !== 'RESOLVED' && <p className="text-sm text-steel">{t('admin.support.resolveNote')}</p>}
        <Button type="submit" disabled={!changed} loading={update.isPending}>{t('admin.support.saveSettings')}</Button>
      </form>
    </Panel>
  );
}
