import { useId, useState, type FormEvent } from 'react';
import { useTranslation } from 'react-i18next';
import { Tag, X } from 'lucide-react';
import { Button, IconButton } from '@/components/ui/Button';
import { SelectField, TextField } from '@/components/ui/Field';
import { toast } from '@/components/ui/toast-store';
import { ApiError } from '@/lib/api';
import { formatPrice } from '@/features/catalog/format';
import { PROVINCES } from '@/features/account/types';
import { RewardBox } from '@/features/rewards/RewardBox';
import { formatPoints } from '@/features/rewards/format';
import { useApplyCoupon, useEstimate, useRemoveCoupon } from './queries';
import type { CartView, CouponView } from './types';
import { bagErrorMessage } from './errors';

const PROVINCE_KEY = 'bs.estimateProvince';

function savedProvince(): string | null {
  try {
    const value = localStorage.getItem(PROVINCE_KEY);
    return value && (PROVINCES as readonly string[]).includes(value) ? value : null;
  } catch {
    return null;
  }
}

/** 0.09975 -> "9.975%". */
function percent(rate: number): string {
  return `${Number((rate * 100).toFixed(3))}%`;
}

/**
 * The bag's summary (spec section 9): subtotal, coupon, standard delivery and, once a province is chosen,
 * an estimate of tax and the total. Every amount comes from the server.
 */
export function BagSummary({ cart }: { cart: CartView }) {
  const { t } = useTranslation();
  const [province, setProvince] = useState<string | null>(savedProvince);
  const estimate = useEstimate(province, cart);
  const coupon = cart.coupon;
  const discountActive = coupon !== undefined && coupon.problem === undefined;

  const chooseProvince = (value: string) => {
    const next = value === '' ? null : value;
    setProvince(next);
    try {
      if (next) localStorage.setItem(PROVINCE_KEY, next);
      else localStorage.removeItem(PROVINCE_KEY);
    } catch {
      // Private windows may block storage; the estimate still works for this visit.
    }
  };

  const est = estimate.data;
  return (
    <div className="flex flex-col gap-4">
      <dl className="flex flex-col gap-2 text-sm">
        <Row label={t('bag.subtotalItems', { count: cart.itemCount })} value={formatPrice(cart.subtotal)} />
        {cart.savings > 0 && <Row label={t('bag.savings')} value={`−${formatPrice(cart.savings)}`} tone="sale" />}
        {cart.promotion && (
          <Row label={t('bag.promotion', { name: cart.promotion.name })} tone="sale"
            value={cart.promotion.discount > 0 ? `−${formatPrice(cart.promotion.discount)}` : t('bag.delivery.free')} />
        )}
        {discountActive && cart.couponDiscount > 0 && (
          <Row label={t('bag.coupon.discount', { code: coupon.code })} value={`−${formatPrice(cart.couponDiscount)}`} tone="sale" />
        )}
        {cart.reward && cart.reward.points > 0 && (
          <Row label={t('rewards.line', { points: formatPoints(cart.reward.points) })} value={`−${formatPrice(cart.reward.discount)}`} tone="sale" />
        )}
        <Row label={t('bag.delivery.standard')}
          value={cart.shipping === 0
            ? (cart.reward?.freeShipping ? t('rewards.freeDelivery') : t('bag.delivery.free'))
            : formatPrice(cart.shipping)} />
        {est && est.taxes.map((tax) => (
          <Row key={tax.type} label={t('bag.tax.line', { type: tax.type, rate: percent(tax.rate) })} value={formatPrice(tax.amount)} />
        ))}
        <div className="flex justify-between border-t border-line pt-3 text-base">
          <dt className="font-semibold">{est ? t('bag.estimatedTotal') : t('bag.totalBeforeTax')}</dt>
          <dd className="font-bold">{formatPrice(est ? est.total : cart.estimatedTotal)}</dd>
        </div>
      </dl>
      {cart.freeShippingRemaining > 0 && (
        <p className="text-sm font-semibold text-moss">
          {t('bag.delivery.remaining', { amount: formatPrice(cart.freeShippingRemaining) })}
        </p>
      )}
      <SelectField
        label={t('bag.tax.province')}
        hint={t('bag.tax.hint')}
        value={province ?? ''}
        onChange={(e) => chooseProvince(e.target.value)}
        options={[
          { value: '', label: t('bag.tax.choose') },
          ...PROVINCES.map((code) => ({ value: code, label: t(`account.provinces.${code}`) })),
        ]}
      />
      {estimate.isError && <p role="alert" className="text-sm text-brick">{bagErrorMessage(t, estimate.error)}</p>}
      <CouponBox coupon={coupon} />
      {cart.reward && <RewardBox reward={cart.reward} />}
    </div>
  );
}

function Row({ label, value, tone }: { label: string; value: string; tone?: 'sale' }) {
  return (
    <div className={tone === 'sale' ? 'flex justify-between text-brick' : 'flex justify-between'}>
      <dt>{label}</dt>
      <dd className="font-semibold">{value}</dd>
    </div>
  );
}

/** One code per order: a field to add it, or the applied code with its status and a remove button. */
function CouponBox({ coupon }: { coupon?: CouponView }) {
  const { t } = useTranslation();
  const apply = useApplyCoupon();
  const remove = useRemoveCoupon();
  const [code, setCode] = useState('');
  const [error, setError] = useState<string | null>(null);
  const statusId = useId();

  if (coupon) {
    return (
      <div className="flex items-start gap-3 rounded-card border border-line bg-paper p-3 text-sm">
        <Tag aria-hidden="true" className="mt-0.5 size-4 shrink-0" />
        <div className="flex-1" id={statusId}>
          <p className="font-semibold">{coupon.code}</p>
          <p className="text-steel">{coupon.description}</p>
          {coupon.problem && (
            <p role="status" className="mt-1 font-semibold text-brick">
              {t(`bag.coupon.problem.${coupon.problem}`, {
                amount: coupon.problem === 'MIN_SPEND' && coupon.amount !== undefined ? formatPrice(coupon.amount) : undefined,
                count: coupon.problem === 'NEEDS_MORE_ITEMS' ? coupon.amount : undefined,
              })}
            </p>
          )}
        </div>
        <IconButton label={t('bag.coupon.remove', { code: coupon.code })} className="-m-2" disabled={remove.isPending}
          onClick={() => remove.mutate(undefined, {
            onSuccess: () => toast.success(t('bag.coupon.removed')),
            onError: (e) => toast.error(bagErrorMessage(t, e)),
          })}>
          <X aria-hidden="true" className="size-4" />
        </IconButton>
      </div>
    );
  }

  const submit = (e: FormEvent) => {
    e.preventDefault();
    const value = code.trim();
    if (value === '') {
      setError(t('bag.coupon.required'));
      return;
    }
    setError(null);
    apply.mutate(value, {
      onSuccess: () => {
        setCode('');
        toast.success(t('bag.coupon.applied'));
      },
      // The server explains why a code was refused, in the customer's words.
      onError: (err) => setError(err instanceof ApiError && err.code === 'COUPON_REJECTED' ? err.message : bagErrorMessage(t, err)),
    });
  };

  return (
    <form onSubmit={submit} noValidate className="flex items-end gap-2">
      <TextField
        label={t('bag.coupon.label')}
        className="flex-1"
        value={code}
        maxLength={40}
        autoComplete="off"
        autoCapitalize="characters"
        spellCheck={false}
        onChange={(e) => setCode(e.target.value)}
        error={error ?? undefined}
      />
      <Button type="submit" variant="secondary" loading={apply.isPending} className={error ? 'mb-6' : undefined}>
        {t('bag.coupon.apply')}
      </Button>
    </form>
  );
}
