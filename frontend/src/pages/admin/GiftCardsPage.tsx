import { useState } from 'react';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router';
import { useTranslation } from 'react-i18next';
import { ArrowLeft, Ban, Gift, Plus, RefreshCw, RotateCcw, Search, Wallet } from 'lucide-react';
import { Badge, type BadgeTone } from '@/components/ui/Badge';
import { Button } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { SelectField, TextAreaField, TextField } from '@/components/ui/Field';
import { EmptyState, Skeleton } from '@/components/ui/States';
import { toast } from '@/components/ui/toast-store';
import { ApiError } from '@/lib/api';
import { AdminPageHeader, FormAlert, LoadError, Pagination, Panel, StatCard } from '@/features/admin/components';
import { formatDateTime, saveErrorMessage } from '@/features/admin/format';
import { formatMoney } from '@/features/admin/products/options';
import { useGiftCard, useGiftCardAction, useGiftCardSummary, useGiftCards, useIssueGiftCard } from '@/features/admin/giftcards/queries';
import type { GiftCardDetail, GiftCardStatus } from '@/features/admin/giftcards/types';

const STATUSES: readonly GiftCardStatus[] = ['ACTIVE', 'DISABLED'];
const TONES: Record<GiftCardStatus, BadgeTone> = { ACTIVE: 'success', DISABLED: 'dark' };
const EMAIL = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;

/** /admin/gift-cards: every e-gift card, sold or issued, with what is still on it. Codes are never shown. */
export function GiftCardsPage() {
  const { t } = useTranslation();
  const [params, setParams] = useSearchParams();
  const filters = { q: params.get('q') ?? '', status: params.get('status') ?? '', page: Math.max(1, Number(params.get('page')) || 1) };
  const [draft, setDraft] = useState(filters);
  const [issuing, setIssuing] = useState(false);
  const cards = useGiftCards(filters);
  const summary = useGiftCardSummary();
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
      <AdminPageHeader title={t('admin.giftCards.title')} description={t('admin.giftCards.intro')}
        actions={<Button icon={<Plus className="size-4" aria-hidden="true" />} onClick={() => setIssuing(true)}>{t('admin.giftCards.issue')}</Button>} />
      {summary.data && (
        <ul className="grid gap-4 sm:grid-cols-2">
          <StatCard tone="mint" icon={<Gift className="size-5" aria-hidden="true" />} value={summary.data.activeCards}
            label={t('admin.giftCards.activeCards')} />
          <StatCard tone="amber" icon={<Wallet className="size-5" aria-hidden="true" />} value={formatMoney(summary.data.outstanding)}
            label={t('admin.giftCards.outstanding')} />
        </ul>
      )}
      <Panel>
        <form role="search" className="flex flex-wrap items-end gap-3 border-b border-line p-4"
          onSubmit={(event) => { event.preventDefault(); apply({ q: draft.q.trim(), status: draft.status }); }}>
          <div className="min-w-56 flex-1">
            <TextField label={t('admin.giftCards.search')} type="search" value={draft.q} onChange={(e) => setDraft({ ...draft, q: e.target.value })} />
          </div>
          <div className="w-48">
            <SelectField label={t('admin.status')} value={draft.status} onChange={(e) => setDraft({ ...draft, status: e.target.value })}
              options={[{ value: '', label: t('admin.giftCards.allStatuses') },
                ...STATUSES.map((s) => ({ value: s, label: t(`admin.giftCards.status.${s}`) }))]} />
          </div>
          <Button type="submit" variant="secondary" icon={<Search className="size-4" aria-hidden="true" />}>{t('admin.search')}</Button>
        </form>
        {cards.isPending ? (
          <div aria-busy="true" className="grid gap-2 p-4">{[0, 1, 2, 3].map((n) => <Skeleton key={n} className="h-14 w-full" />)}</div>
        ) : cards.isError ? (
          <LoadError error={cards.error} onRetry={() => void cards.refetch()} />
        ) : cards.data.items.length === 0 ? (
          <EmptyState icon={<Gift className="size-8" aria-hidden="true" />}
            title={filters.q || filters.status ? t('admin.giftCards.noMatch') : t('admin.giftCards.empty')} />
        ) : (
          <div className="overflow-x-auto" tabIndex={0} role="region" aria-label={t('admin.giftCards.title')}>
            <table className="w-full min-w-[52rem] text-left text-sm">
              <caption className="sr-only">{t('admin.giftCards.title')}</caption>
              <thead className="border-b border-line text-steel">
                <tr>
                  <th scope="col" className="px-4 py-3 font-semibold">{t('admin.giftCards.card')}</th>
                  <th scope="col" className="px-3 py-3 font-semibold">{t('admin.giftCards.recipient')}</th>
                  <th scope="col" className="px-3 py-3 font-semibold">{t('admin.status')}</th>
                  <th scope="col" className="px-3 py-3 text-right font-semibold">{t('admin.giftCards.initial')}</th>
                  <th scope="col" className="px-3 py-3 text-right font-semibold">{t('admin.giftCards.balance')}</th>
                  <th scope="col" className="px-4 py-3 font-semibold">{t('admin.giftCards.created')}</th>
                </tr>
              </thead>
              <tbody>
                {cards.data.items.map((row) => (
                  <tr key={row.id} className="border-b border-line last:border-0">
                    <td className="px-4 py-3">
                      <Link to={`/admin/gift-cards/${row.id}`} className="font-mono font-semibold hover:underline">····{row.last4}</Link>
                      <p className="text-steel">{t(`admin.giftCards.source.${row.source}`)}{row.purchaseNumber && ` · ${row.purchaseNumber}`}</p>
                    </td>
                    <td className="px-3 py-3">{row.recipientName ?? '—'}<p className="text-steel">{row.recipientEmail}</p></td>
                    <td className="px-3 py-3"><Badge tone={TONES[row.status]}>{t(`admin.giftCards.status.${row.status}`)}</Badge></td>
                    <td className="px-3 py-3 text-right tabular-nums">{formatMoney(row.initialAmount)}</td>
                    <td className="px-3 py-3 text-right font-semibold tabular-nums">{formatMoney(row.balance)}</td>
                    <td className="px-4 py-3 text-steel">{formatDateTime(row.createdAt)}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </Panel>
      {cards.data && <Pagination page={cards.data.page} pageSize={cards.data.pageSize} total={cards.data.total} onPage={(p) => apply({ page: p })} />}
      {issuing && <IssueDialog onClose={() => setIssuing(false)} />}
    </div>
  );
}

function IssueDialog({ onClose }: { onClose: () => void }) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const issue = useIssueGiftCard();
  const [form, setForm] = useState({ amount: '', recipientName: '', recipientEmail: '', message: '', reason: '' });
  const [errors, setErrors] = useState<Record<string, string>>({});
  const [formError, setFormError] = useState<string | null>(null);
  const set = (field: keyof typeof form) => (e: { target: { value: string } }) => setForm({ ...form, [field]: e.target.value });

  const submit = () => {
    const next: Record<string, string> = {};
    const amount = Number(form.amount);
    if (!/^\d+(\.\d{1,2})?$/.test(form.amount.trim()) || amount < 1 || amount > 1000) next.amount = t('admin.giftCards.amountInvalid');
    if (!form.recipientName.trim()) next.recipientName = t('auth.required');
    if (!EMAIL.test(form.recipientEmail.trim())) next.recipientEmail = t('checkout.emailInvalid');
    if (form.reason.trim().length < 3) next.reason = t('admin.giftCards.reasonRequired');
    setErrors(next);
    if (Object.keys(next).length > 0) return;
    setFormError(null);
    issue.mutate({ amount, recipientName: form.recipientName.trim(), recipientEmail: form.recipientEmail.trim(),
      message: form.message.trim() || undefined, reason: form.reason.trim() }, {
      onSuccess: (card) => {
        toast.success(t('admin.giftCards.issued', { amount: formatMoney(card.initialAmount), email: card.recipientEmail ?? '' }));
        onClose();
        navigate(`/admin/gift-cards/${card.id}`);
      },
      onError: (e) => {
        if (e instanceof ApiError) setErrors(Object.fromEntries(e.fieldErrors.map((f) => [f.field, f.message])));
        setFormError(saveErrorMessage(t, e));
      },
    });
  };

  return (
    <Dialog open onClose={onClose} title={t('admin.giftCards.issueTitle')} description={t('admin.giftCards.issueBody')}
      footer={
        <div className="flex flex-wrap justify-end gap-3">
          <Button variant="ghost" onClick={onClose}>{t('common.cancel')}</Button>
          <Button type="submit" form="issue-gift-card" loading={issue.isPending}>{t('admin.giftCards.issueSend')}</Button>
        </div>
      }>
      <form id="issue-gift-card" noValidate className="grid gap-4" onSubmit={(event) => { event.preventDefault(); submit(); }}>
        <FormAlert message={formError} />
        <TextField label={t('admin.giftCards.amount')} inputMode="decimal" required value={form.amount} error={errors.amount}
          hint={t('admin.giftCards.amountHint')} onChange={set('amount')} />
        <div className="grid gap-4 sm:grid-cols-2">
          <TextField label={t('admin.giftCards.recipientName')} required value={form.recipientName} error={errors.recipientName} onChange={set('recipientName')} />
          <TextField label={t('admin.giftCards.recipientEmail')} type="email" required value={form.recipientEmail} error={errors.recipientEmail}
            onChange={set('recipientEmail')} />
        </div>
        <TextAreaField label={t('admin.giftCards.message')} rows={2} maxLength={300} value={form.message} error={errors.message}
          hint={t('admin.giftCards.messageHint')} onChange={set('message')} />
        <TextAreaField label={t('admin.giftCards.reason')} required rows={2} maxLength={300} value={form.reason} error={errors.reason}
          hint={t('admin.giftCards.reasonHint')} onChange={set('reason')} />
      </form>
    </Dialog>
  );
}

/** /admin/gift-cards/:id: one card, its ledger, and what staff can do with it. */
export function GiftCardDetailPage() {
  const { t } = useTranslation();
  const { id = '' } = useParams();
  const card = useGiftCard(id);
  return (
    <div className="grid gap-6 [&>*]:min-w-0">
      <Link to="/admin/gift-cards" className="inline-flex items-center gap-1 justify-self-start text-sm font-semibold hover:underline">
        <ArrowLeft className="size-4" aria-hidden="true" />{t('admin.giftCards.back')}
      </Link>
      {card.isPending ? (
        <div aria-busy="true" className="grid gap-4"><Skeleton className="h-10 w-72" /><Skeleton className="h-64 w-full" /></div>
      ) : card.isError ? (
        <LoadError error={card.error} onRetry={() => void card.refetch()} />
      ) : (
        <Card view={card.data} />
      )}
    </div>
  );
}

function Card({ view }: { view: GiftCardDetail }) {
  const { t } = useTranslation();
  const action = useGiftCardAction(view.id);
  const [dialog, setDialog] = useState<'disable' | 'reissue' | null>(null);
  const [error, setError] = useState<string | null>(null);
  const replaced = view.replacedById !== undefined;

  const enable = () => {
    setError(null);
    action.mutate({ kind: 'enable', version: view.version }, {
      onSuccess: () => toast.success(t('admin.giftCards.enabled', { last4: view.last4 })),
      onError: (e) => setError(saveErrorMessage(t, e)),
    });
  };

  return (
    <>
      <AdminPageHeader title={t('admin.giftCards.cardTitle', { last4: view.last4 })}
        description={`${t(`admin.giftCards.source.${view.source}`)} · ${formatDateTime(view.createdAt)}${view.createdBy ? ` · ${view.createdBy}` : ''}`}
        actions={replaced ? undefined : (
          <div className="flex flex-wrap gap-2">
            {view.status === 'ACTIVE' ? (
              <Button variant="secondary" icon={<Ban className="size-4" aria-hidden="true" />} onClick={() => setDialog('disable')}>
                {t('admin.giftCards.disable')}
              </Button>
            ) : (
              <Button variant="secondary" loading={action.isPending} icon={<RotateCcw className="size-4" aria-hidden="true" />} onClick={enable}>
                {t('admin.giftCards.enable')}
              </Button>
            )}
            {view.balance > 0 && (
              <Button variant="secondary" icon={<RefreshCw className="size-4" aria-hidden="true" />} onClick={() => setDialog('reissue')}>
                {t('admin.giftCards.reissue')}
              </Button>
            )}
          </div>
        )} />
      <FormAlert message={error} />
      {view.status === 'DISABLED' && (
        <p role="status" className="rounded-card border border-brick bg-brick-soft p-4 text-sm">
          <strong>{t('admin.giftCards.status.DISABLED')}</strong>
          {view.statusReason && <> — {view.statusReason}</>}
          {replaced && <> · <Link className="font-semibold underline" to={`/admin/gift-cards/${view.replacedById}`}>
            {t('admin.giftCards.replacedBy', { last4: view.replacedByLast4 })}</Link></>}
        </p>
      )}

      <ul className="grid grid-cols-2 gap-4 lg:grid-cols-4">
        <Fact label={t('admin.giftCards.balance')} value={formatMoney(view.balance)} />
        <Fact label={t('admin.giftCards.initial')} value={formatMoney(view.initialAmount)} />
        <Fact label={t('admin.status')} value={t(`admin.giftCards.status.${view.status}`)} />
        <Fact label={t('admin.giftCards.uses')} value={String(view.ledger.filter((e) => e.kind === 'REDEEM').length)} />
      </ul>

      <div className="grid gap-6 lg:grid-cols-[minmax(0,2fr)_minmax(0,1fr)] [&>*]:min-w-0">
        <Panel>
          <h2 className="px-4 pt-4 font-display text-lg font-bold">{t('admin.giftCards.ledger')}</h2>
          <div className="overflow-x-auto" tabIndex={0} role="region" aria-label={t('admin.giftCards.ledger')}>
            <table className="w-full min-w-[40rem] text-left text-sm">
              <caption className="sr-only">{t('admin.giftCards.ledger')}</caption>
              <thead className="border-b border-line text-steel">
                <tr>
                  <th scope="col" className="px-4 py-3 font-semibold">{t('admin.giftCards.when')}</th>
                  <th scope="col" className="px-3 py-3 font-semibold">{t('admin.giftCards.what')}</th>
                  <th scope="col" className="px-3 py-3 text-right font-semibold">{t('admin.giftCards.change')}</th>
                  <th scope="col" className="px-4 py-3 text-right font-semibold">{t('admin.giftCards.balanceAfter')}</th>
                </tr>
              </thead>
              <tbody>
                {view.ledger.map((entry) => (
                  <tr key={entry.id} className="border-b border-line last:border-0">
                    <td className="px-4 py-3 text-steel">{formatDateTime(entry.at)}</td>
                    <td className="px-3 py-3">
                      <span className="font-semibold">{t(`admin.giftCards.kind.${entry.kind}`)}</span>
                      {entry.orderNumber && <> · <Link to={`/admin/orders/${entry.orderNumber}`} className="font-mono hover:underline">{entry.orderNumber}</Link></>}
                      {(entry.note || entry.by) && <p className="text-steel">{[entry.note, entry.by].filter(Boolean).join(' · ')}</p>}
                    </td>
                    <td className={`px-3 py-3 text-right font-semibold tabular-nums ${entry.amount < 0 ? 'text-brick' : 'text-moss'}`}>
                      {entry.amount > 0 ? '+' : '−'}{formatMoney(Math.abs(entry.amount))}
                    </td>
                    <td className="px-4 py-3 text-right tabular-nums">{formatMoney(entry.balanceAfter)}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </Panel>
        <Panel className="grid content-start gap-3 p-4 text-sm">
          <h2 className="font-display text-lg font-bold">{t('admin.giftCards.details')}</h2>
          <dl className="grid gap-2">
            <Detail label={t('admin.giftCards.recipient')} value={[view.recipientName, view.recipientEmail].filter(Boolean).join(' · ')} />
            <Detail label={t('admin.giftCards.from')} value={view.senderName} />
            <Detail label={t('admin.giftCards.message')} value={view.message} />
            <Detail label={t('admin.giftCards.purchase')} value={view.purchaseNumber && `${view.purchaseNumber}${view.buyerEmail ? ` · ${view.buyerEmail}` : ''}`} />
            {view.replacesId !== undefined && (
              <div>
                <dt className="text-steel">{t('admin.giftCards.replaces')}</dt>
                <dd><Link to={`/admin/gift-cards/${view.replacesId}`} className="font-mono font-semibold hover:underline">····{view.replacesLast4}</Link></dd>
              </div>
            )}
          </dl>
          <p className="text-steel">{t('admin.giftCards.codeNote')}</p>
        </Panel>
      </div>
      {dialog === 'disable' && <DisableDialog view={view} onClose={() => setDialog(null)} />}
      {dialog === 'reissue' && <ReissueDialog view={view} onClose={() => setDialog(null)} />}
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

function Detail({ label, value }: { label: string; value?: string }) {
  if (!value) return null;
  return (
    <div>
      <dt className="text-steel">{label}</dt>
      <dd className="break-words">{value}</dd>
    </div>
  );
}

function DisableDialog({ view, onClose }: { view: GiftCardDetail; onClose: () => void }) {
  const { t } = useTranslation();
  const action = useGiftCardAction(view.id);
  const [reason, setReason] = useState('');
  const [error, setError] = useState<string | undefined>();
  const [formError, setFormError] = useState<string | null>(null);
  const submit = () => {
    if (reason.trim().length < 3) {
      setError(t('admin.giftCards.reasonRequired'));
      return;
    }
    setError(undefined);
    action.mutate({ kind: 'disable', reason: reason.trim(), version: view.version }, {
      onSuccess: () => { toast.success(t('admin.giftCards.disabled', { last4: view.last4 })); onClose(); },
      onError: (e) => setFormError(saveErrorMessage(t, e)),
    });
  };
  return (
    <Dialog open onClose={onClose} title={t('admin.giftCards.disableTitle', { last4: view.last4 })} description={t('admin.giftCards.disableBody')}
      footer={
        <div className="flex flex-wrap justify-end gap-3">
          <Button variant="ghost" onClick={onClose}>{t('common.cancel')}</Button>
          <Button type="submit" form="disable-gift-card" loading={action.isPending}>{t('admin.giftCards.disable')}</Button>
        </div>
      }>
      <form id="disable-gift-card" noValidate className="grid gap-4" onSubmit={(event) => { event.preventDefault(); submit(); }}>
        <FormAlert message={formError} />
        <TextAreaField label={t('admin.giftCards.reason')} required rows={3} maxLength={300} value={reason} error={error}
          onChange={(e) => setReason(e.target.value)} />
      </form>
    </Dialog>
  );
}

function ReissueDialog({ view, onClose }: { view: GiftCardDetail; onClose: () => void }) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const action = useGiftCardAction(view.id);
  const [form, setForm] = useState({ recipientName: view.recipientName ?? '', recipientEmail: view.recipientEmail ?? '', reason: '' });
  const [errors, setErrors] = useState<Record<string, string>>({});
  const [formError, setFormError] = useState<string | null>(null);
  const submit = () => {
    const next: Record<string, string> = {};
    if (form.recipientEmail.trim() && !EMAIL.test(form.recipientEmail.trim())) next.recipientEmail = t('checkout.emailInvalid');
    if (form.reason.trim().length < 3) next.reason = t('admin.giftCards.reasonRequired');
    setErrors(next);
    if (Object.keys(next).length > 0) return;
    action.mutate({ kind: 'reissue', reason: form.reason.trim(), version: view.version,
      recipientName: form.recipientName.trim() || undefined, recipientEmail: form.recipientEmail.trim() || undefined }, {
      onSuccess: (card) => {
        toast.success(t('admin.giftCards.reissued', { last4: card.last4, email: card.recipientEmail ?? '' }));
        onClose();
        navigate(`/admin/gift-cards/${card.id}`);
      },
      onError: (e) => setFormError(saveErrorMessage(t, e)),
    });
  };
  return (
    <Dialog open onClose={onClose} title={t('admin.giftCards.reissueTitle', { last4: view.last4 })}
      description={t('admin.giftCards.reissueBody', { amount: formatMoney(view.balance) })}
      footer={
        <div className="flex flex-wrap justify-end gap-3">
          <Button variant="ghost" onClick={onClose}>{t('common.cancel')}</Button>
          <Button type="submit" form="reissue-gift-card" loading={action.isPending}>{t('admin.giftCards.reissueSend')}</Button>
        </div>
      }>
      <form id="reissue-gift-card" noValidate className="grid gap-4" onSubmit={(event) => { event.preventDefault(); submit(); }}>
        <FormAlert message={formError} />
        <div className="grid gap-4 sm:grid-cols-2">
          <TextField label={t('admin.giftCards.recipientName')} value={form.recipientName}
            onChange={(e) => setForm({ ...form, recipientName: e.target.value })} />
          <TextField label={t('admin.giftCards.recipientEmail')} type="email" value={form.recipientEmail} error={errors.recipientEmail}
            onChange={(e) => setForm({ ...form, recipientEmail: e.target.value })} />
        </div>
        <TextAreaField label={t('admin.giftCards.reason')} required rows={2} maxLength={300} value={form.reason} error={errors.reason}
          onChange={(e) => setForm({ ...form, reason: e.target.value })} />
      </form>
    </Dialog>
  );
}
