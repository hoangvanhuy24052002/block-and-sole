import { useId, useState } from 'react';
import { useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { z } from 'zod';
import { useTranslation } from 'react-i18next';
import { Copy } from 'lucide-react';
import { Button } from '@/components/ui/Button';
import { Checkbox, TextField } from '@/components/ui/Field';
import { toast } from '@/components/ui/toast-store';
import { applyServerErrors, errorMessage } from './formErrors';
import { CODE_INPUT, useCodeSchema } from './mfaCode';
import { QrCode } from './QrCode';
import { useConfirmMfaSetup, useStartMfaSetup } from './queries';

/**
 * Connects an authenticator app: start, scan the QR code (or type the key), confirm with a code,
 * then save the recovery codes. Used at sign-in and on the security page.
 */
export function MfaSetupFlow({ onDone, doneLabel }: { onDone: () => void; doneLabel: string }) {
  const { t } = useTranslation();
  const start = useStartMfaSetup();
  const confirm = useConfirmMfaSetup();
  const [formError, setFormError] = useState<string | null>(null);
  const schema = z.object({ code: useCodeSchema() });
  type Values = z.input<typeof schema>;
  const { register, handleSubmit, formState, setError } = useForm<Values, unknown, z.output<typeof schema>>({
    resolver: zodResolver(schema),
    defaultValues: { code: '' },
  });

  if (confirm.data) {
    return <RecoveryCodesPanel codes={confirm.data.codes} onDone={onDone} doneLabel={doneLabel} />;
  }

  if (!start.data) {
    return (
      <div className="grid gap-4">
        {start.isError && <p role="alert" className="text-sm font-medium text-brick">{errorMessage(t, start.error)}</p>}
        <ol className="grid list-decimal gap-2 pl-5 text-steel">
          <li>{t('auth.twoStep.setupStep1')}</li>
          <li>{t('auth.twoStep.setupStep2')}</li>
          <li>{t('auth.twoStep.setupStep3')}</li>
        </ol>
        <div>
          <Button onClick={() => start.mutate()} loading={start.isPending}>{t('auth.twoStep.setupStart')}</Button>
        </div>
      </div>
    );
  }

  const onSubmit = handleSubmit(async ({ code }) => {
    setFormError(null);
    try {
      await confirm.mutateAsync(code);
    } catch (error) {
      setFormError(applyServerErrors(t, error, setError, ['code']));
    }
  });

  const groupedKey = start.data.key.match(/.{1,4}/g)?.join(' ') ?? start.data.key;
  return (
    <div className="grid gap-6">
      <div className="flex flex-col gap-6 sm:flex-row sm:items-start">
        <div className="shrink-0 self-start border border-line p-2">
          <QrCode value={start.data.uri} label={t('auth.twoStep.qrLabel')} />
        </div>
        <div className="min-w-0">
          <p className="text-steel">{t('auth.twoStep.scan')}</p>
          <p className="mt-4 text-sm font-semibold">{t('auth.twoStep.keyLabel')}</p>
          <p className="mt-1 break-all font-mono text-lg tracking-wider" data-testid="mfa-key">{groupedKey}</p>
        </div>
      </div>
      <form noValidate onSubmit={onSubmit} className="grid max-w-xs gap-4">
        {formError && <p role="alert" className="text-sm font-medium text-brick">{formError}</p>}
        <TextField label={t('auth.twoStep.codeLabel')} hint={t('auth.twoStep.codeHint')} required {...CODE_INPUT}
          error={formState.errors.code?.message} {...register('code')} />
        <div>
          <Button type="submit" loading={confirm.isPending}>{t('auth.twoStep.confirm')}</Button>
        </div>
      </form>
    </div>
  );
}

/** Recovery codes, shown once. The person confirms they saved them before moving on. */
export function RecoveryCodesPanel({ codes, onDone, doneLabel }: { codes: string[]; onDone: () => void; doneLabel: string }) {
  const { t } = useTranslation();
  const [saved, setSaved] = useState(false);
  const headingId = useId();

  const copy = async () => {
    try {
      await navigator.clipboard.writeText(codes.join('\n'));
      toast.success(t('auth.twoStep.copied'));
    } catch {
      toast.error(t('auth.twoStep.copyFailed'));
    }
  };

  return (
    <section aria-labelledby={headingId} className="grid gap-5">
      <div>
        <h2 id={headingId} className="text-xl font-bold">{t('auth.twoStep.codesTitle')}</h2>
        <p className="mt-2 text-steel">{t('auth.twoStep.codesBody')}</p>
      </div>
      <ol className="grid grid-cols-2 gap-x-6 gap-y-2 rounded-card border border-line bg-offwhite p-5 font-mono text-lg"
        data-testid="recovery-codes">
        {codes.map((code) => <li key={code}>{code}</li>)}
      </ol>
      <div>
        <Button variant="secondary" onClick={() => void copy()}>
          <Copy className="size-4" aria-hidden="true" />
          {t('auth.twoStep.copy')}
        </Button>
      </div>
      <Checkbox label={t('auth.twoStep.savedCheck')} checked={saved} onChange={(e) => setSaved(e.target.checked)} />
      <div>
        <Button onClick={onDone} disabled={!saved}>{doneLabel}</Button>
      </div>
    </section>
  );
}
