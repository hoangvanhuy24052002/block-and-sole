import { useState } from 'react';
import { Link, useNavigate } from 'react-router';
import { useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { z } from 'zod';
import { useTranslation } from 'react-i18next';
import { CircleAlert, Download, Trash2 } from 'lucide-react';
import { Button } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { PasswordField, TextField } from '@/components/ui/Field';
import { ErrorState, Skeleton } from '@/components/ui/States';
import { toast } from '@/components/ui/toast-store';
import { usePageTitle } from '@/lib/usePageTitle';
import { applyServerErrors } from '@/features/auth/formErrors';
import { useDataExport, useDeleteAccount, useDeletionCheck, useForgetAccountOnLeave } from '@/features/account/queries';

/** Account → Privacy: a copy of your data (D114) and deleting the account (D113). */
export function PrivacyPage() {
  const { t } = useTranslation();
  usePageTitle(t('account.privacy.title'));
  return (
    <div className="grid gap-10">
      <header>
        <h1 className="font-display text-3xl font-extrabold tracking-tight">{t('account.privacy.title')}</h1>
        <p className="mt-1 max-w-2xl text-steel">{t('account.privacy.intro')}</p>
      </header>
      <DownloadSection />
      <DeleteSection />
    </div>
  );
}

/** The show/hide labels of the password fields. */
function usePasswordLabels() {
  const { t } = useTranslation();
  return { showLabel: t('auth.password.show'), hideLabel: t('auth.password.hide') };
}

function FormAlert({ message }: { message: string | null }) {
  if (!message) return null;
  return (
    <p role="alert" className="flex items-start gap-2 rounded-control border border-brick p-3 text-sm font-medium text-brick">
      <CircleAlert className="mt-0.5 size-4 shrink-0" aria-hidden="true" />
      {message}
    </p>
  );
}

function DownloadSection() {
  const { t } = useTranslation();
  const exportData = useDataExport();
  const labels = usePasswordLabels();
  const [formError, setFormError] = useState<string | null>(null);
  const schema = z.object({ password: z.string().min(1, t('auth.required')) });
  type Values = z.infer<typeof schema>;
  const { register, handleSubmit, formState, setError, reset } = useForm<Values>({
    resolver: zodResolver(schema),
    defaultValues: { password: '' },
  });
  const onSubmit = handleSubmit(async ({ password }) => {
    setFormError(null);
    try {
      await exportData.mutateAsync(password);
      reset();
      toast.success(t('account.privacy.downloaded'));
    } catch (error) {
      setFormError(applyServerErrors(t, error, setError, ['password']));
    }
  });
  return (
    <section aria-labelledby="privacy-download" className="grid gap-4">
      <h2 id="privacy-download" className="text-2xl">{t('account.privacy.downloadTitle')}</h2>
      <p className="max-w-2xl text-steel">{t('account.privacy.downloadBody')}</p>
      <form noValidate onSubmit={onSubmit} className="grid max-w-md gap-4">
        <FormAlert message={formError} />
        <PasswordField label={t('account.privacy.password')} autoComplete="current-password" required
          {...labels} error={formState.errors.password?.message} {...register('password')} />
        <div>
          <Button type="submit" variant="secondary" loading={exportData.isPending}
            icon={<Download className="size-4" aria-hidden="true" />}>
            {t('account.privacy.download')}
          </Button>
        </div>
      </form>
    </section>
  );
}

function DeleteSection() {
  const { t } = useTranslation();
  const check = useDeletionCheck();
  const [open, setOpen] = useState(false);
  return (
    <section aria-labelledby="privacy-delete" className="grid gap-4 border-t border-line pt-8">
      <h2 id="privacy-delete" className="text-2xl">{t('account.privacy.deleteTitle')}</h2>
      <p className="max-w-2xl text-steel">{t('account.privacy.deleteBody')}</p>
      <ul className="max-w-2xl list-disc space-y-1 pl-5 text-sm text-steel">
        <li>{t('account.privacy.deleteRemoved')}</li>
        <li>{t('account.privacy.deleteKept')}</li>
        <li>{t('account.privacy.deleteReviews')}</li>
      </ul>
      {check.isPending && <Skeleton className="h-10 w-48" />}
      {check.isError && <ErrorState title={t('errors.loadFailed')} onRetry={() => void check.refetch()} />}
      {check.data && (check.data.allowed ? (
        <div>
          <Button variant="danger" icon={<Trash2 className="size-4" aria-hidden="true" />} onClick={() => setOpen(true)}>
            {t('account.privacy.deleteButton')}
          </Button>
        </div>
      ) : (
        <div role="note" className="grid max-w-2xl gap-2 rounded-card border border-line bg-offwhite p-4 text-sm">
          <p className="font-semibold">{check.data.staff ? t('account.privacy.blockedStaff') : t('account.privacy.blockedTitle')}</p>
          {check.data.orders.length > 0 && (
            <p>
              {t('account.privacy.blockedOrders')}{' '}
              {check.data.orders.map((n, i) => (
                <span key={n}>{i > 0 && ', '}<Link to={`/account/orders/${n}`} className="font-semibold underline">{n}</Link></span>
              ))}
            </p>
          )}
          {check.data.returns.length > 0 && (
            <p>
              {t('account.privacy.blockedReturns')}{' '}
              {check.data.returns.map((n, i) => (
                <span key={n}>{i > 0 && ', '}<Link to={`/account/returns/${n}`} className="font-semibold underline">{n}</Link></span>
              ))}
            </p>
          )}
        </div>
      ))}
      {open && <DeleteDialog onClose={() => setOpen(false)} />}
    </section>
  );
}

function DeleteDialog({ onClose }: { onClose: () => void }) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const remove = useDeleteAccount();
  const markDeleted = useForgetAccountOnLeave();
  const labels = usePasswordLabels();
  const [formError, setFormError] = useState<string | null>(null);
  const word = t('account.privacy.confirmWord');
  const schema = z.object({
    password: z.string().min(1, t('auth.required')),
    confirm: z.string().refine((v) => v.trim().toUpperCase() === word, t('account.privacy.typeDelete', { word })),
  });
  type Values = z.infer<typeof schema>;
  const { register, handleSubmit, formState, setError } = useForm<Values>({
    resolver: zodResolver(schema),
    defaultValues: { password: '', confirm: '' },
  });
  const onSubmit = handleSubmit(async ({ password }) => {
    setFormError(null);
    try {
      // The server checks the English word whatever the page's language.
      await remove.mutateAsync({ password, confirm: 'DELETE' });
      markDeleted();
      toast.success(t('account.privacy.deleted'));
      void navigate('/', { replace: true });
    } catch (error) {
      setFormError(applyServerErrors(t, error, setError, ['password']));
    }
  });
  return (
    <Dialog open onClose={onClose} title={t('account.privacy.dialogTitle')} description={t('account.privacy.dialogBody')}>
      <form noValidate onSubmit={onSubmit} className="grid gap-4">
        <FormAlert message={formError} />
        <PasswordField label={t('account.privacy.password')} autoComplete="current-password" required
          {...labels} error={formState.errors.password?.message} {...register('password')} />
        <TextField label={t('account.privacy.confirmLabel', { word })} autoComplete="off" required
          error={formState.errors.confirm?.message} {...register('confirm')} />
        <div className="flex flex-wrap justify-end gap-3 pt-2">
          <Button variant="ghost" onClick={onClose}>{t('common.cancel')}</Button>
          <Button type="submit" variant="danger" loading={remove.isPending}>{t('account.privacy.deleteForever')}</Button>
        </div>
      </form>
    </Dialog>
  );
}
