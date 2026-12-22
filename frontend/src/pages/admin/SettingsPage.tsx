import { useState, type ReactNode } from 'react';
import { useForm } from 'react-hook-form';
import { Link } from 'react-router';
import { zodResolver } from '@hookform/resolvers/zod';
import { z } from 'zod';
import { useTranslation } from 'react-i18next';
import type { TFunction } from 'i18next';
import { CircleAlert, CircleCheck, ExternalLink, Pencil } from 'lucide-react';
import { Badge } from '@/components/ui/Badge';
import { Button, IconButton } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { Checkbox, TextAreaField, TextField } from '@/components/ui/Field';
import { Skeleton } from '@/components/ui/States';
import { toast } from '@/components/ui/toast-store';
import { AdminPageHeader, FormAlert, FrenchFields, LoadError, Panel } from '@/features/admin/components';
import { formatDateTime, saveErrorMessage } from '@/features/admin/format';
import { useAdminPages, useAdminSettings, useSavePage, useSaveSettings } from '@/features/admin/marketing/queries';
import { SETTING_GROUPS, type Integrations, type PageView, type SettingItem } from '@/features/admin/marketing/types';
import { applyServerErrors } from '@/features/auth/formErrors';
import { ApiError } from '@/lib/api';

/** Form field names cannot contain dots (react-hook-form reads them as paths). */
const fieldName = (key: string) => key.replaceAll('.', '__');

function problem(t: TFunction, item: SettingItem, raw: string): string | true {
  const value = raw.trim();
  if (value === '') return item.required ? t('auth.required') : true;
  if (value.length > item.maxLength) return t('admin.settings.tooLong', { max: item.maxLength });
  switch (item.kind) {
    case 'MONEY':
      if (!/^\d{1,6}(\.\d{1,2})?$/.test(value)) return t('admin.offers.moneyFormat');
      break;
    case 'INTEGER':
      if (!/^\d+$/.test(value)) return t('admin.settings.wholeNumber');
      break;
    case 'URL':
      if (!/^https:\/\/\S+$/.test(value)) return t('admin.homepage.httpsOnly');
      break;
    case 'EMAIL':
      if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(value)) return t('admin.settings.emailFormat');
      break;
    case 'PHONE':
      if (!/^[+0-9 ().-]{7,25}$/.test(value)) return t('admin.settings.phoneFormat');
      break;
    default:
      if (/[<>]/.test(value)) return t('admin.homepage.plainText');
  }
  if ((item.kind === 'MONEY' || item.kind === 'INTEGER') && (item.min !== undefined || item.max !== undefined)) {
    const n = Number(value);
    if ((item.min !== undefined && n < Number(item.min)) || (item.max !== undefined && n > Number(item.max))) {
      return t('admin.settings.between', { min: item.min ?? '0', max: item.max ?? '' });
    }
  }
  return true;
}

/** Store details, delivery prices, returns, low-stock level, social links, service status and policy pages. */
export function SettingsPage() {
  const { t } = useTranslation();
  const settings = useAdminSettings();

  return (
    <div className="grid gap-6 [&>*]:min-w-0">
      <AdminPageHeader title={t('admin.settings.title')} description={t('admin.settings.intro')} />
      {settings.isPending ? (
        <Skeleton className="h-96 w-full" />
      ) : settings.isError ? (
        <LoadError error={settings.error} onRetry={() => void settings.refetch()} />
      ) : (
        <div className="grid gap-6 xl:grid-cols-[minmax(0,1fr)_24rem] xl:items-start">
          <SettingsForm key={settings.data.settings.map((s) => s.version).join('-')} items={settings.data.settings} />
          <div className="grid gap-6">
            <IntegrationsPanel integrations={settings.data.integrations} />
            <PolicyPages />
          </div>
        </div>
      )}
    </div>
  );
}

function SettingsForm({ items }: { items: SettingItem[] }) {
  const { t } = useTranslation();
  const save = useSaveSettings();
  const [formError, setFormError] = useState<string | null>(null);
  const defaults = Object.fromEntries(items.map((item) => [fieldName(item.key), item.value]));
  const { register, handleSubmit, formState, setError, reset } = useForm<Record<string, string>>({ defaultValues: defaults });
  const e = formState.errors;

  const onSubmit = handleSubmit(async (values) => {
    setFormError(null);
    const changes = items
      .filter((item) => item.kind !== 'READ_ONLY' && (values[fieldName(item.key)] ?? '').trim() !== item.value)
      .map((item) => ({ key: item.key, value: (values[fieldName(item.key)] ?? '').trim(), version: item.version }));
    if (changes.length === 0) {
      toast.info(t('admin.settings.nothingChanged'));
      return;
    }
    try {
      await save.mutateAsync(changes);
      toast.success(t('admin.settings.saved', { count: changes.length }));
    } catch (error) {
      if (error instanceof ApiError && error.code === 'VALIDATION_FAILED' && error.fieldErrors.length > 0) {
        for (const fieldError of error.fieldErrors) {
          setError(fieldName(fieldError.field), { type: 'server', message: fieldError.message }, { shouldFocus: true });
        }
        setFormError(t('admin.settings.fixFields'));
      } else {
        setFormError(saveErrorMessage(t, error));
      }
    }
  });

  return (
    <form noValidate onSubmit={onSubmit} className="grid gap-6">
      <FormAlert message={formError} />
      {SETTING_GROUPS.map((group) => {
        const groupItems = items.filter((item) => item.group === group);
        if (groupItems.length === 0) return null;
        return (
          <Panel key={group} className="grid gap-4 p-5">
            <div>
              <h2 className="text-lg font-bold">{t(`admin.settings.groups.${group}`)}</h2>
              <p className="text-sm text-steel">{t(`admin.settings.groupHints.${group}`)}</p>
            </div>
            <div className="grid gap-4 md:grid-cols-2">
              {groupItems.map((item) => {
                const name = fieldName(item.key);
                const common = {
                  label: t(`admin.settings.labels.${name}` as never, { defaultValue: item.key }),
                  hint: item.description,
                  required: item.required,
                  error: e[name]?.message,
                };
                if (item.kind === 'READ_ONLY') {
                  return <TextField key={item.key} {...common} required={false} readOnly value={item.value}
                    className="bg-offwhite text-steel" />;
                }
                if (item.kind === 'LONG_TEXT') {
                  return (
                    <div key={item.key} className="md:col-span-2">
                      <TextAreaField {...common} rows={2} maxLength={item.maxLength}
                        {...register(name, { validate: (v) => problem(t, item, v) })} />
                    </div>
                  );
                }
                return (
                  <TextField key={item.key} {...common} maxLength={item.maxLength}
                    type={item.kind === 'EMAIL' ? 'email' : item.kind === 'URL' ? 'url' : item.kind === 'PHONE' ? 'tel' : 'text'}
                    inputMode={item.kind === 'MONEY' ? 'decimal' : item.kind === 'INTEGER' ? 'numeric' : undefined}
                    {...register(name, { validate: (v) => problem(t, item, v) })} />
                );
              })}
            </div>
          </Panel>
        );
      })}
      <div className="flex flex-wrap gap-3">
        <Button type="submit" loading={save.isPending}>{t('admin.settings.save')}</Button>
        <Button variant="ghost" onClick={() => { reset(defaults); setFormError(null); }}>{t('admin.settings.undo')}</Button>
      </div>
    </form>
  );
}

function Status({ ok, label, detail, children }: { ok: boolean; label: string; detail: string; children?: ReactNode }) {
  return (
    <li className="flex items-start gap-3">
      {ok ? <CircleCheck className="mt-0.5 size-5 shrink-0 text-moss" aria-hidden="true" />
        : <CircleAlert className="mt-0.5 size-5 shrink-0 text-brick" aria-hidden="true" />}
      <div>
        <p className="font-semibold">{label}</p>
        <p className="text-sm text-steel">{detail}</p>
        {children}
      </div>
    </li>
  );
}

/** Whether payment, email and image storage are set up. Keys are never shown; they live in the server's environment. */
function IntegrationsPanel({ integrations: i }: { integrations: Integrations }) {
  const { t } = useTranslation();
  return (
    <Panel className="grid gap-4 p-5">
      <div>
        <h2 className="text-lg font-bold">{t('admin.settings.integrations')}</h2>
        <p className="text-sm text-steel">{t('admin.settings.integrationsHint')}</p>
      </div>
      <ul className="grid gap-4">
        <Status ok={i.paymentConfigured}
          label={t('admin.settings.payment')}
          detail={i.paymentConfigured
            ? t(`admin.settings.paymentMode.${i.paymentMode ?? 'UNKNOWN'}`)
            : t('admin.settings.paymentMissing')} />
        <Status ok={i.paymentWebhookConfigured} label={t('admin.settings.webhook')}
          detail={i.paymentWebhookConfigured ? t('admin.settings.webhookOk') : t('admin.settings.webhookMissing')} />
        <Status ok={i.refundsFailed === 0} label={t('admin.settings.refunds')}
          detail={i.refundsFailed === 0 ? t('admin.settings.refundsOk') : t('admin.settings.refundsFailed', { count: i.refundsFailed })}>
          {i.refundsFailedOrders.length > 0 && (
            <ul className="mt-1 flex flex-wrap gap-x-4 text-sm font-semibold">
              {i.refundsFailedOrders.map((number) => (
                <li key={number}><Link to={`/admin/orders/${number}`} className="inline-flex min-h-8 items-center underline underline-offset-2">{number}</Link></li>
              ))}
            </ul>
          )}
        </Status>
        <Status ok={i.emailConfigured && i.emailFailedLastWeek === 0 && i.emailWaitingOverHour === 0}
          label={t('admin.settings.email')}
          detail={!i.emailConfigured ? t('admin.settings.emailMissing')
            : t('admin.settings.emailDetail', { from: i.emailFrom ?? '', failed: i.emailFailedLastWeek, waiting: i.emailWaitingOverHour })} />
        <Status ok label={t('admin.settings.images')} detail={t(`admin.settings.imageStorage.${i.imageStorage === 'LOCAL' ? 'LOCAL' : 'OTHER'}`)} />
      </ul>
    </Panel>
  );
}

function PolicyPages() {
  const { t } = useTranslation();
  const pages = useAdminPages();
  const [editing, setEditing] = useState<PageView | null>(null);
  return (
    <Panel className="grid gap-4 p-5">
      <div>
        <h2 className="text-lg font-bold">{t('admin.settings.pages')}</h2>
        <p className="text-sm text-steel">{t('admin.settings.pagesHint')}</p>
      </div>
      {pages.isPending ? <Skeleton className="h-32 w-full" />
        : pages.isError ? <LoadError error={pages.error} onRetry={() => void pages.refetch()} />
          : (
            <ul className="divide-y divide-line">
              {pages.data.map((page) => (
                <li key={page.slug} className="flex items-center gap-3 py-2">
                  <div className="min-w-0 flex-1">
                    <a href={`/help/${page.slug}`} target="_blank" rel="noopener noreferrer"
                      className="inline-flex items-center gap-1 font-semibold underline-offset-2 hover:underline">
                      {page.title} <ExternalLink className="size-3.5" aria-hidden="true" />
                      <span className="sr-only">{t('admin.opensNewTab')}</span>
                    </a>
                    <p className="text-xs text-steel">{t('admin.settings.pageUpdated', { date: formatDateTime(page.updatedAt) })}</p>
                  </div>
                  <Badge tone={page.legalReviewed ? 'success' : 'sale'}>
                    {page.legalReviewed ? t('admin.settings.reviewed') : t('admin.settings.draft')}
                  </Badge>
                  <IconButton label={t('admin.editNamed', { name: page.title })} onClick={() => setEditing(page)}>
                    <Pencil className="size-4" aria-hidden="true" />
                  </IconButton>
                </li>
              ))}
            </ul>
          )}
      <Dialog open={editing !== null} onClose={() => setEditing(null)} title={t('admin.settings.editPage')}>
        {editing && <PageForm key={editing.slug} page={editing} onDone={() => setEditing(null)} />}
      </Dialog>
    </Panel>
  );
}

function PageForm({ page, onDone }: { page: PageView; onDone: () => void }) {
  const { t } = useTranslation();
  const save = useSavePage();
  const [formError, setFormError] = useState<string | null>(null);
  const schema = z.object({
    title: z.string().trim().min(1, t('auth.required')).max(80),
    body: z.string().trim().min(1, t('auth.required')).max(20000).refine((v) => !/[<>]/.test(v), t('admin.homepage.plainText')),
    legalReviewed: z.boolean(),
    titleFr: z.string().trim().max(80),
    bodyFr: z.string().trim().max(20000).refine((v) => !/[<>]/.test(v), t('admin.homepage.plainText')),
  }).superRefine((v, ctx) => {
    // A page shows its French only with both a title and a text (D112).
    if ((v.titleFr === '') !== (v.bodyFr === '')) {
      ctx.addIssue({ code: 'custom', path: [v.titleFr ? 'bodyFr' : 'titleFr'], message: t('admin.french.pageBoth') });
    }
  });
  type Values = z.infer<typeof schema>;
  const { register, handleSubmit, formState, setError } = useForm<Values>({
    resolver: zodResolver(schema),
    defaultValues: {
      title: page.title, body: page.body, legalReviewed: page.legalReviewed,
      titleFr: page.titleFr ?? '', bodyFr: page.bodyFr ?? '',
    },
  });
  const e = formState.errors;
  const onSubmit = handleSubmit(async (v) => {
    setFormError(null);
    try {
      await save.mutateAsync({
        slug: page.slug,
        input: { ...v, titleFr: v.titleFr || undefined, bodyFr: v.bodyFr || undefined, version: page.version },
      });
      toast.success(t('admin.settings.pageSaved', { name: v.title }));
      onDone();
    } catch (error) {
      const message = applyServerErrors(t, error, setError, ['title', 'body', 'titleFr', 'bodyFr']);
      setFormError(message === null ? null : saveErrorMessage(t, error));
    }
  });
  return (
    <form noValidate onSubmit={onSubmit} className="grid gap-4">
      <FormAlert message={formError} />
      <TextField label={t('admin.settings.pageTitle')} required maxLength={80} error={e.title?.message} {...register('title')} />
      <TextAreaField label={t('admin.settings.pageBody')} hint={t('admin.settings.pageBodyHint')} required rows={14}
        error={e.body?.message} {...register('body')} />
      <FrenchFields>
        <TextField lang="fr" label={t('admin.french.field', { label: t('admin.settings.pageTitle') })} maxLength={80}
          error={e.titleFr?.message} {...register('titleFr')} />
        <TextAreaField lang="fr" label={t('admin.french.field', { label: t('admin.settings.pageBody') })} rows={14}
          error={e.bodyFr?.message} {...register('bodyFr')} />
      </FrenchFields>
      <Checkbox label={t('admin.settings.reviewedLabel')} {...register('legalReviewed')} />
      <div className="flex flex-wrap gap-3 pt-2">
        <Button type="submit" loading={save.isPending}>{t('admin.save')}</Button>
        <Button variant="ghost" onClick={onDone}>{t('common.cancel')}</Button>
      </div>
    </form>
  );
}
