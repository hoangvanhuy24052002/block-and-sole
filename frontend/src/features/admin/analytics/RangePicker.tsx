import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Button } from '@/components/ui/Button';
import { SelectField, TextField } from '@/components/ui/Field';
import { DEFAULT_ZONE, PRESETS, type Preset, presetOf, presetRange } from './range';
import type { Range } from './types';

/** Preset menu plus from/to dates for a custom range. {@code current} is the range the server answered with. */
export function RangePicker({ current, onChange }: { current?: Range; onChange: (range: { from: string; to: string }) => void }) {
  const { t } = useTranslation();
  const zone = current?.timeZone ?? DEFAULT_ZONE;
  const selected: Preset = current ? presetOf(current.from, current.to, zone) : '30d';
  const [custom, setCustom] = useState(selected === 'custom');
  const [draft, setDraft] = useState({ from: current?.from ?? '', to: current?.to ?? '' });
  const [error, setError] = useState<string | undefined>();
  const shown: Preset = custom ? 'custom' : selected;

  const choose = (value: Preset) => {
    if (value === 'custom') {
      setCustom(true);
      setDraft({ from: current?.from ?? '', to: current?.to ?? '' });
      return;
    }
    setCustom(false);
    const range = presetRange(value, zone);
    if (range) onChange(range);
  };
  const applyCustom = () => {
    if (!draft.from || !draft.to || draft.from > draft.to) {
      setError(t('admin.analytics.rangeInvalid'));
      return;
    }
    setError(undefined);
    onChange(draft);
  };

  return (
    <form className="flex flex-wrap items-end gap-3" onSubmit={(e) => { e.preventDefault(); applyCustom(); }}>
      <div className="w-44">
        <SelectField label={t('admin.analytics.period')} value={shown} onChange={(e) => choose(e.target.value as Preset)}
          options={PRESETS.map((p) => ({ value: p, label: t(`admin.analytics.preset.${p}`) }))} />
      </div>
      {shown === 'custom' && (
        <>
          <div className="w-40">
            <TextField label={t('admin.analytics.from')} type="date" value={draft.from} error={error}
              onChange={(e) => setDraft({ ...draft, from: e.target.value })} />
          </div>
          <div className="w-40">
            <TextField label={t('admin.analytics.to')} type="date" value={draft.to} onChange={(e) => setDraft({ ...draft, to: e.target.value })} />
          </div>
          <Button type="submit" variant="secondary">{t('admin.analytics.apply')}</Button>
        </>
      )}
    </form>
  );
}
