import { Link } from 'react-router';
import { useTranslation } from 'react-i18next';
import { Award } from 'lucide-react';
import { SelectField } from '@/components/ui/Field';
import { toast } from '@/components/ui/toast-store';
import { formatPrice } from '@/features/catalog/format';
import { bagErrorMessage } from '@/features/cart/errors';
import { useSetReward } from '@/features/cart/queries';
import type { RewardView } from '@/features/cart/types';
import { formatPoints } from './format';

/**
 * Spend points on the bag (members only): whole steps, at most the balance and the share of the merchandise
 * points may pay. The server checks again at checkout.
 */
export function RewardBox({ reward }: { reward: RewardView }) {
  const { t } = useTranslation();
  const set = useSetReward();
  const steps = Math.floor(reward.maxPoints / reward.stepPoints);
  const choose = (value: string) => {
    const points = Number(value);
    set.mutate(points, {
      onSuccess: () => toast.success(points === 0 ? t('rewards.bag.removed') : t('rewards.bag.applied', { points: formatPoints(points) })),
      onError: (e) => toast.error(bagErrorMessage(t, e)),
    });
  };
  const options = [{ value: '0', label: t('rewards.bag.none') }];
  for (let i = 1; i <= steps; i++) {
    const points = i * reward.stepPoints;
    options.push({ value: String(points), label: t('rewards.bag.option', { points: formatPoints(points), amount: formatPrice(i * reward.stepValue) }) });
  }
  return (
    <div className="flex flex-col gap-3 rounded-card border border-line bg-paper p-3 text-sm">
      <p className="flex items-center gap-2 font-semibold">
        <Award aria-hidden="true" className="size-4" />{t('rewards.bag.title')}
      </p>
      <p className="text-steel">
        {t('rewards.bag.balance', { points: formatPoints(reward.balance) })}
        {' '}<Link to="/account/rewards" className="underline underline-offset-4 hover:text-ink">{t('rewards.bag.details')}</Link>
      </p>
      {steps > 0 ? (
        <SelectField label={t('rewards.bag.use')} value={String(reward.points)} disabled={set.isPending}
          hint={t('rewards.bag.hint', { points: formatPoints(reward.stepPoints), amount: formatPrice(reward.stepValue) })}
          onChange={(e) => choose(e.target.value)} options={options} />
      ) : (
        <p>{t('rewards.bag.notEnough', { points: formatPoints(reward.stepPoints), amount: formatPrice(reward.stepValue) })}</p>
      )}
      {reward.requested > reward.points && (
        <p role="status" className="font-semibold text-brick">
          {t('rewards.bag.reduced', { requested: formatPoints(reward.requested), points: formatPoints(reward.points) })}
        </p>
      )}
    </div>
  );
}
