import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Button } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { TextField } from '@/components/ui/Field';
import { toast } from '@/components/ui/toast-store';
import { ApiError, api } from '@/lib/api';
import { FormAlert, Panel } from '@/features/admin/components';
import { formatDateTime } from '@/features/admin/format';
import { orderErrorMessage } from '@/features/admin/orders/options';
import { formatMoney } from '@/features/admin/products/options';
import type { RewardsView } from '@/features/rewards/types';

const MAX = 10_000;

function useCustomerRewards(id: number) {
  return useQuery({
    queryKey: ['admin', 'customers', 'rewards', id],
    queryFn: ({ signal }) => api<RewardsView>(`/admin/customers/${id}/rewards?pageSize=5`, { signal }),
    retry: false,
  });
}

/** A customer's points: level, balance, latest activity and a manual adjustment with a reason (D80). */
export function CustomerRewards({ id, name }: { id: number; name: string }) {
  const { t } = useTranslation();
  const rewards = useCustomerRewards(id);
  const [adjusting, setAdjusting] = useState(false);
  // Staff, or a customer without the rewards role: the server answers 404 and the panel stays out of the way.
  if (rewards.isError && rewards.error instanceof ApiError && rewards.error.status === 404) return null;
  return (
    <Panel className="grid gap-3 p-4 text-sm">
      <h2 className="font-display text-lg font-bold">{t('admin.rewards.title')}</h2>
      {rewards.isPending ? (
        <p className="text-steel">{t('admin.rewards.loading')}</p>
      ) : rewards.isError ? (
        <FormAlert message={orderErrorMessage(t, rewards.error)} />
      ) : (
        <>
          <dl className="grid grid-cols-2 gap-2">
            <div><dt className="text-steel">{t('admin.rewards.level')}</dt><dd className="font-semibold">{t(`admin.rewards.levels.${rewards.data.summary.level}`)}</dd></div>
            <div><dt className="text-steel">{t('admin.rewards.balance')}</dt><dd className="font-semibold tabular-nums">{rewards.data.summary.balance.toLocaleString('en-CA')}</dd></div>
            <div><dt className="text-steel">{t('admin.rewards.spend')}</dt><dd className="font-semibold tabular-nums">{formatMoney(rewards.data.summary.spend)}</dd></div>
            <div><dt className="text-steel">{t('admin.rewards.expires')}</dt><dd className="font-semibold">{rewards.data.summary.expiresAt ? formatDateTime(rewards.data.summary.expiresAt) : '—'}</dd></div>
          </dl>
          {rewards.data.history.items.length > 0 && (
            <ul className="grid gap-2 border-t border-line pt-3">
              {rewards.data.history.items.map((a) => (
                <li key={a.id} className="flex justify-between gap-3">
                  <span className="min-w-0">
                    <span className="block font-semibold">{t(`admin.rewards.kinds.${a.kind}`)}{a.orderNumber && <span className="font-mono font-normal"> · {a.orderNumber}</span>}</span>
                    {a.note && <span className="block break-words text-steel">{a.note}</span>}
                    <span className="block text-steel">{formatDateTime(a.createdAt)}</span>
                  </span>
                  <span className="shrink-0 font-semibold tabular-nums">{a.points > 0 ? '+' : '−'}{Math.abs(a.points).toLocaleString('en-CA')}</span>
                </li>
              ))}
            </ul>
          )}
          <Button variant="secondary" className="justify-self-start" onClick={() => setAdjusting(true)}>{t('admin.rewards.adjust')}</Button>
          {adjusting && <AdjustDialog id={id} name={name} balance={rewards.data.summary.balance} onClose={() => setAdjusting(false)} />}
        </>
      )}
    </Panel>
  );
}

function AdjustDialog({ id, name, balance, onClose }: { id: number; name: string; balance: number; onClose: () => void }) {
  const { t } = useTranslation();
  const client = useQueryClient();
  const [points, setPoints] = useState('');
  const [reason, setReason] = useState('');
  const [errors, setErrors] = useState<{ points?: string; reason?: string }>({});
  const [formError, setFormError] = useState<string | null>(null);
  const adjust = useMutation({
    mutationFn: (body: { points: number; reason: string }) =>
      api<RewardsView>(`/admin/customers/${id}/rewards/adjustments`, { method: 'POST', body }),
    onSuccess: (view) => client.setQueryData(['admin', 'customers', 'rewards', id], view),
  });
  const submit = () => {
    const value = Number(points);
    const next: typeof errors = {};
    if (!/^-?\d+$/.test(points.trim()) || value === 0 || Math.abs(value) > MAX) next.points = t('admin.rewards.pointsRange', { max: MAX.toLocaleString('en-CA') });
    else if (balance + value < 0) next.points = t('admin.rewards.belowZero', { balance: balance.toLocaleString('en-CA') });
    if (!reason.trim()) next.reason = t('admin.rewards.reasonRequired');
    else if (/[<>]/.test(reason)) next.reason = t('admin.rewards.reasonChars');
    setErrors(next);
    if (next.points || next.reason) return;
    setFormError(null);
    adjust.mutate({ points: value, reason: reason.trim() }, {
      onSuccess: () => {
        toast.success(t('admin.rewards.adjusted'));
        onClose();
      },
      onError: (e) => setFormError(orderErrorMessage(t, e)),
    });
  };
  return (
    <Dialog open onClose={onClose} title={t('admin.rewards.adjustTitle', { name })} description={t('admin.rewards.adjustBody')}
      footer={<>
        <Button variant="ghost" onClick={onClose}>{t('common.cancel')}</Button>
        <Button loading={adjust.isPending} onClick={submit}>{t('admin.rewards.save')}</Button>
      </>}>
      <div className="grid gap-4">
        <FormAlert message={formError} />
        <TextField label={t('admin.rewards.points')} hint={t('admin.rewards.pointsHint')} inputMode="numeric" value={points}
          error={errors.points} onChange={(e) => setPoints(e.target.value)} required />
        <TextField label={t('admin.rewards.reason')} hint={t('admin.rewards.reasonHint')} maxLength={200} value={reason}
          error={errors.reason} onChange={(e) => setReason(e.target.value)} required />
      </div>
    </Dialog>
  );
}
