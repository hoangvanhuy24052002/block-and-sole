import { useId, useState, type ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import { Button } from '@/components/ui/Button';
import { Checkbox, SelectField, TextAreaField } from '@/components/ui/Field';
import { cn } from '@/lib/cn';
import { errorMessage } from '@/features/auth/formErrors';
import { formatPrice } from '@/features/catalog/format';
import { formatDate } from '@/features/orders/format';
import { checkPicks, estimate, pickable, toRequest, type Pick, type PickProblem } from './format';
import { RETURN_REASONS, type NewReturn, type ReturnMethod, type ReturnOptions, type ReturnReason, type ReturnType } from './types';

/**
 * The return or exchange request: which units, a refund or another size, the reason, and how the items come
 * back (by mail at the customer's cost, or free at a store). Used by the account and by guest Track order.
 */
export function ReturnRequestForm({ options, onSubmit, submitting, error }: {
  options: ReturnOptions;
  onSubmit: (request: NewReturn) => void;
  submitting: boolean;
  error: unknown;
}) {
  const { t } = useTranslation();
  const [type, setType] = useState<ReturnType>('RETURN');
  const [method, setMethod] = useState<ReturnMethod>('MAIL');
  const [reason, setReason] = useState<ReturnReason | ''>('');
  const [comment, setComment] = useState('');
  const [picks, setPicks] = useState<Record<number, Pick>>({});
  const [problem, setProblem] = useState<PickProblem | 'noReason'>(null);
  const canExchange = options.items.some((i) => pickable(i, 'EXCHANGE'));

  const toggle = (id: number, on: boolean) => {
    setProblem(null);
    setPicks((current) => (on
      ? { ...current, [id]: { quantity: 1, exchangeSku: '' } }
      : Object.fromEntries(Object.entries(current).filter(([key]) => Number(key) !== id))));
  };
  const change = (id: number, patch: Partial<Pick>) => {
    setProblem(null);
    setPicks((current) => {
      const now = current[id];
      return now ? { ...current, [id]: { ...now, ...patch } } : current;
    });
  };

  const submit = () => {
    const found = checkPicks(options.items, picks, type);
    if (found) return setProblem(found);
    if (!reason) return setProblem('noReason');
    onSubmit(toRequest(options.items, picks, { type, method, reason, comment }));
  };

  const total = estimate(options.items.filter((i) => pickable(i, type)), picks);
  return (
    <form noValidate className="flex flex-col gap-8" onSubmit={(e) => { e.preventDefault(); submit(); }}>
      {options.deadline && (
        <p className="text-sm text-steel">{t('returns.form.deadline', { date: formatDate(options.deadline), days: options.windowDays })}</p>
      )}

      {canExchange && (
        <Choice legend={t('returns.form.typeLegend')} name="type" value={type}
          onChange={(v) => { setType(v); setProblem(null); }}
          options={[
            { value: 'RETURN', label: t('returns.type.RETURN'), hint: t('returns.form.refundHint') },
            { value: 'EXCHANGE', label: t('returns.type.EXCHANGE'), hint: t('returns.form.exchangeHint') },
          ]} />
      )}

      <fieldset className="flex flex-col gap-3">
        <legend className="mb-3 text-lg font-bold">{t('returns.form.itemsLegend')}</legend>
        {problem === 'noItems' && <p role="alert" className="text-sm font-semibold text-brick">{t('returns.form.noItems')}</p>}
        {problem === 'noSize' && <p role="alert" className="text-sm font-semibold text-brick">{t('returns.form.noSize')}</p>}
        <ul className="flex flex-col divide-y divide-line border-y border-line">
          {options.items.map((item) => {
            const can = pickable(item, type);
            const pick = picks[item.orderItemId];
            return (
              <li key={item.orderItemId} className={cn('flex flex-col gap-3 py-4', !can && 'text-steel')}>
                <div className="flex flex-col gap-1 sm:flex-row sm:items-start sm:justify-between">
                  {can ? (
                    <Checkbox checked={Boolean(pick)} onChange={(e) => toggle(item.orderItemId, e.target.checked)}
                      label={<span className="font-semibold">{item.brand} {item.name}</span>} />
                  ) : (
                    <p className="font-semibold">{item.brand} {item.name}</p>
                  )}
                  <p className="text-sm font-semibold sm:text-right">
                    {t('returns.form.paidEach', { amount: formatPrice(item.paidPerUnit) })}
                  </p>
                </div>
                <p className="text-sm text-steel sm:pl-7">
                  {item.colourway} · {t('bag.size', { size: item.size })} · {t('orders.qty', { count: item.quantity })}
                  {!can && ` · ${item.returnable < 1 ? t('returns.form.notReturnable') : t('returns.form.noOtherSize')}`}
                </p>
                {pick && (
                  <div className="grid gap-3 sm:grid-cols-2 sm:pl-7">
                    {item.returnable > 1 && (
                      <SelectField label={t('returns.form.quantity')} value={String(pick.quantity)}
                        onChange={(e) => change(item.orderItemId, { quantity: Number(e.target.value) })}
                        options={Array.from({ length: item.returnable }, (_, i) => ({ value: String(i + 1), label: String(i + 1) }))} />
                    )}
                    {type === 'EXCHANGE' && (
                      <SelectField label={t('returns.form.newSize')} required value={pick.exchangeSku}
                        error={problem === 'noSize' && !pick.exchangeSku ? t('returns.form.noSize') : undefined}
                        onChange={(e) => change(item.orderItemId, { exchangeSku: e.target.value })}
                        options={[{ value: '', label: t('returns.form.chooseSize') },
                          ...item.exchangeSizes.filter((s) => s.available).map((s) => ({ value: s.sku, label: s.size }))]} />
                    )}
                  </div>
                )}
              </li>
            );
          })}
        </ul>
      </fieldset>

      <SelectField label={t('returns.form.reason')} required value={reason}
        error={problem === 'noReason' ? t('returns.form.noReason') : undefined}
        onChange={(e) => { setReason(e.target.value as ReturnReason | ''); setProblem(null); }}
        options={[{ value: '', label: t('returns.form.chooseReason') },
          ...RETURN_REASONS.map((r) => ({ value: r, label: t(`returns.reason.${r}`) }))]} />

      <Choice legend={t('returns.form.methodLegend')} name="method" value={method} onChange={setMethod}
        options={[
          { value: 'MAIL', label: t('returns.method.MAIL'), hint: t('returns.form.mailHint') },
          { value: 'STORE', label: t('returns.method.STORE'), hint: t('returns.form.storeHint') },
        ]} />

      <TextAreaField label={t('returns.form.comment')} hint={t('returns.form.commentHint')} maxLength={500} rows={3}
        value={comment} onChange={(e) => setComment(e.target.value)} />

      <div className="flex flex-col gap-4 rounded-card bg-offwhite p-6">
        {type === 'RETURN' ? (
          <>
            <p className="flex justify-between text-base">
              <span className="font-semibold">{t('returns.form.estimate')}</span>
              <span className="font-bold">{formatPrice(total)}</span>
            </p>
            <p className="text-sm text-steel">{t('returns.form.estimateNote')}</p>
          </>
        ) : (
          <p className="text-sm text-steel">{t('returns.form.exchangeNote')}</p>
        )}
        {Boolean(error) && <p role="alert" className="text-sm font-semibold text-brick">{errorMessage(t, error)}</p>}
        <Button type="submit" size="lg" loading={submitting}>
          {type === 'RETURN' ? t('returns.form.submitReturn') : t('returns.form.submitExchange')}
        </Button>
      </div>
    </form>
  );
}

/** A labelled group of radio cards. */
function Choice<T extends string>({ legend, name, value, onChange, options }: {
  legend: string;
  name: string;
  value: T;
  onChange: (value: T) => void;
  options: Array<{ value: T; label: string; hint: ReactNode }>;
}) {
  const id = useId();
  return (
    <fieldset>
      <legend className="mb-3 text-lg font-bold">{legend}</legend>
      <div className="grid gap-3 sm:grid-cols-2">
        {options.map((o) => (
          <label key={o.value} htmlFor={`${id}-${o.value}`}
            className={cn('flex cursor-pointer gap-3 rounded-card border p-4',
              value === o.value ? 'border-ink bg-offwhite' : 'border-line hover:border-steel')}>
            <input id={`${id}-${o.value}`} type="radio" name={`${name}-${id}`} value={o.value} checked={value === o.value}
              onChange={() => onChange(o.value)} className="mt-1 size-4 shrink-0 accent-ink" />
            <span className="flex flex-col gap-1">
              <span className="font-semibold">{o.label}</span>
              <span className="text-sm text-steel">{o.hint}</span>
            </span>
          </label>
        ))}
      </div>
    </fieldset>
  );
}
