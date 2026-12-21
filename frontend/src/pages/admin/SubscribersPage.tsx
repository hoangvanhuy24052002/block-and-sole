import { useState } from 'react';
import { useSearchParams } from 'react-router';
import { useTranslation } from 'react-i18next';
import { MailCheck, Search, UserX } from 'lucide-react';
import { Badge } from '@/components/ui/Badge';
import { Button } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { SelectField, TextField } from '@/components/ui/Field';
import { EmptyState, Skeleton } from '@/components/ui/States';
import { toast } from '@/components/ui/toast-store';
import { AdminPageHeader, LoadError, Pagination, Panel, StatCard } from '@/features/admin/components';
import { formatDateTime } from '@/features/admin/format';
import { actionErrorMessage } from '@/features/admin/inventory/options';
import { useRemoveSubscriber, useSubscriber, useSubscribers } from '@/features/admin/campaigns/queries';
import { TOPICS } from '@/features/marketing/types';

/** /admin/subscribers: who may get marketing email, and the record of every consent change (D101, D102). */
export function SubscribersPage() {
  const { t } = useTranslation();
  const [params, setParams] = useSearchParams();
  const q = params.get('q') ?? '';
  const topic = params.get('topic') ?? '';
  const page = Math.max(1, Number(params.get('page')) || 1);
  const [text, setText] = useState(q);
  const [open, setOpen] = useState<number | null>(null);
  const list = useSubscribers(q, topic, page);
  const apply = (next: { q?: string; topic?: string; page?: number }) => {
    const merged = { q, topic, page: 1, ...next };
    const out: Record<string, string> = {};
    if (merged.q) out.q = merged.q;
    if (merged.topic) out.topic = merged.topic;
    if (merged.page > 1) out.page = String(merged.page);
    setParams(out);
  };
  const tones = ['sky', 'mint', 'amber'] as const;
  return (
    <div className="grid gap-6 [&>*]:min-w-0">
      <AdminPageHeader title={t('admin.subscribers.title')} description={t('admin.subscribers.intro')} />
      {list.data && (
        <ul className="grid grid-cols-1 gap-4 sm:grid-cols-3">
          {TOPICS.map((tp, i) => (
            <StatCard key={tp} tone={tones[i] ?? 'sky'} icon={<MailCheck className="size-5" aria-hidden="true" />}
              value={list.data.topicCounts[tp] ?? 0} label={t(`marketing.topics.${tp}`)} />
          ))}
        </ul>
      )}
      <Panel>
        <form role="search" className="grid gap-3 border-b border-line p-4 sm:grid-cols-[2fr_1fr_auto] sm:items-end"
          onSubmit={(e) => { e.preventDefault(); apply({ q: text.trim() }); }}>
          <TextField label={t('admin.subscribers.search')} type="search" value={text} maxLength={100} onChange={(e) => setText(e.target.value)} />
          <SelectField label={t('admin.campaigns.topic')} value={topic} onChange={(e) => apply({ topic: e.target.value })}
            options={[{ value: '', label: t('admin.subscribers.anyTopic') }, ...TOPICS.map((v) => ({ value: v, label: t(`marketing.topics.${v}`) }))]} />
          <Button type="submit" variant="secondary" icon={<Search className="size-4" aria-hidden="true" />}>{t('admin.search')}</Button>
        </form>
        {list.isPending ? (
          <div aria-busy="true" className="grid gap-2 p-4">{[0, 1, 2].map((n) => <Skeleton key={n} className="h-12 w-full" />)}</div>
        ) : list.isError ? (
          <LoadError error={list.error} onRetry={() => void list.refetch()} />
        ) : list.data.items.length === 0 ? (
          <EmptyState icon={<MailCheck className="size-8" aria-hidden="true" />} title={t('admin.subscribers.empty')} />
        ) : (
          <div className="overflow-x-auto" tabIndex={0} role="region" aria-label={t('admin.subscribers.title')}>
            <table className="w-full min-w-[40rem] text-left text-sm">
              <caption className="sr-only">{t('admin.subscribers.title')}</caption>
              <thead className="border-b border-line text-steel">
                <tr>
                  <th scope="col" className="px-4 py-3 font-semibold">{t('admin.subscribers.email')}</th>
                  <th scope="col" className="px-3 py-3 font-semibold">{t('admin.subscribers.topics')}</th>
                  <th scope="col" className="px-4 py-3 font-semibold">{t('admin.subscribers.since')}</th>
                </tr>
              </thead>
              <tbody>
                {list.data.items.map((s) => (
                  <tr key={s.id} className="border-b border-line last:border-0">
                    <td className="px-4 py-3">
                      <button type="button" className="font-semibold underline-offset-4 hover:underline" onClick={() => setOpen(s.id)}>{s.email}</button>
                      {s.account && <Badge className="ml-2">{t('admin.subscribers.account')}</Badge>}
                    </td>
                    <td className="px-3 py-3">
                      {s.topics.length === 0 && s.waiting.length === 0 ? <span className="text-steel">{t('admin.subscribers.none')}</span> : (
                        <span className="flex flex-wrap gap-1">
                          {s.topics.map((tp) => <Badge key={tp} tone="success">{t(`marketing.topics.${tp}`)}</Badge>)}
                          {s.waiting.map((tp) => <Badge key={tp}>{t('admin.subscribers.waiting', { topic: t(`marketing.topics.${tp}`) })}</Badge>)}
                        </span>
                      )}
                    </td>
                    <td className="px-4 py-3 text-steel">{formatDateTime(s.createdAt)}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
        {list.data && <div className="px-4 pb-4"><Pagination page={page} pageSize={25} total={list.data.total} onPage={(p) => apply({ page: p })} /></div>}
      </Panel>
      <SubscriberDialog id={open} onClose={() => setOpen(null)} />
    </div>
  );
}

function SubscriberDialog({ id, onClose }: { id: number | null; onClose: () => void }) {
  const { t } = useTranslation();
  const detail = useSubscriber(id);
  const remove = useRemoveSubscriber();
  const [confirm, setConfirm] = useState(false);
  const s = detail.data?.subscriber;
  const subscribed = !!s && (s.topics.length > 0 || s.waiting.length > 0);
  return (
    <Dialog open={id !== null} onClose={() => { setConfirm(false); onClose(); }} variant="drawer"
      title={s?.email ?? t('admin.subscribers.title')}
      footer={subscribed ? (confirm ? (
        <>
          <Button variant="ghost" onClick={() => setConfirm(false)}>{t('common.cancel')}</Button>
          <Button variant="danger" loading={remove.isPending} onClick={() => id !== null && remove.mutate(id, {
            onSuccess: () => { setConfirm(false); toast.success(t('admin.subscribers.removed')); },
            onError: (err) => toast.error(actionErrorMessage(t, err)),
          })}>{t('admin.subscribers.removeConfirm')}</Button>
        </>
      ) : (
        <Button variant="secondary" icon={<UserX className="size-4" aria-hidden="true" />} onClick={() => setConfirm(true)}>{t('admin.subscribers.remove')}</Button>
      )) : undefined}>
      {detail.isPending ? <Skeleton className="h-40 w-full" /> : detail.isError ? (
        <LoadError error={detail.error} onRetry={() => void detail.refetch()} />
      ) : (
        <div className="grid gap-4 text-sm">
          {confirm && <p role="alert" className="font-semibold">{t('admin.subscribers.removeBody')}</p>}
          <h3 className="font-semibold">{t('admin.subscribers.history')}</h3>
          <ol className="grid gap-2">
            {detail.data.history.map((h, i) => (
              <li key={i} className="rounded-control border border-line p-2">
                <p className="font-semibold">
                  {t(`admin.subscribers.action.${h.action}`)}
                  {h.topic && <>: {t(`marketing.topics.${h.topic}`)}</>}
                </p>
                <p className="text-steel">
                  {formatDateTime(h.at)} · {t(`admin.subscribers.source.${h.source}`)}
                  {h.campaign && <> · {h.campaign}</>}
                </p>
              </li>
            ))}
          </ol>
        </div>
      )}
    </Dialog>
  );
}
