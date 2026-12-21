import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { z } from 'zod';
import { Button } from '@/components/ui/Button';
import { SelectField, TextAreaField, TextField } from '@/components/ui/Field';
import { applyServerErrors } from '@/features/auth/formErrors';
import { AttachmentPicker } from './components';
import { CATEGORIES, type Category, type ContactForm, type ContactOptions } from './types';

const PLAIN = /^[^<>]*$/;

/**
 * The form that opens a ticket. With {@code guest} it also asks for a name and email, and replies go to that
 * email with a private link (D94). {@code onSubmit} rejects with the API error so it can be shown on the fields.
 */
export function TicketForm({ options, guest, submitLabel, onSubmit, defaultOrderNumber }: {
  options: ContactOptions;
  guest: boolean;
  submitLabel: string;
  onSubmit: (data: ContactForm, files: File[]) => Promise<void>;
  defaultOrderNumber?: string;
}) {
  const { t } = useTranslation();
  const [files, setFiles] = useState<File[]>([]);
  const [formError, setFormError] = useState<string | null>(null);
  const plain = t('support.plainText');
  const schema = z.object({
    name: guest ? z.string().trim().min(1, t('support.nameRequired')).max(120).regex(PLAIN, plain) : z.string().optional(),
    email: guest ? z.string().trim().email(t('checkout.emailInvalid')).max(254) : z.string().optional(),
    category: z.enum(CATEGORIES, { message: t('support.categoryRequired') }),
    subject: z.string().trim().min(1, t('support.subjectRequired')).max(150).regex(PLAIN, plain),
    message: z.string().trim().min(1, t('support.messageRequired')).max(5000).regex(PLAIN, plain),
    orderNumber: z.string().trim().regex(/^$|^BS-[0-9A-Z]{8}$/i, t('track.numberInvalid')),
    storeId: z.string(),
  });
  type Values = z.infer<typeof schema>;
  const { register, handleSubmit, setError, formState } = useForm<Values>({
    resolver: zodResolver(schema),
    defaultValues: { name: '', email: '', category: '' as Category, subject: '', message: '', orderNumber: defaultOrderNumber ?? '', storeId: '' },
  });
  const e = formState.errors;

  const submit = handleSubmit(async (v) => {
    setFormError(null);
    const data: ContactForm = {
      category: v.category,
      subject: v.subject.trim(),
      message: v.message.trim(),
      orderNumber: v.orderNumber ? v.orderNumber.toUpperCase() : undefined,
      storeId: v.storeId ? Number(v.storeId) : undefined,
      ...(guest ? { name: v.name?.trim(), email: v.email?.trim() } : {}),
    };
    try {
      await onSubmit(data, files);
    } catch (error) {
      setFormError(applyServerErrors(t, error, setError, ['name', 'email', 'category', 'subject', 'message', 'orderNumber', 'storeId']));
    }
  });

  return (
    <form className="flex flex-col gap-5" noValidate onSubmit={(ev) => void submit(ev)}>
      {guest && (
        <div className="grid gap-x-4 gap-y-5 sm:grid-cols-2">
          <TextField label={t('support.name')} autoComplete="name" required maxLength={120} error={e.name?.message} {...register('name')} />
          <TextField label={t('support.email')} type="email" autoComplete="email" required maxLength={254} error={e.email?.message} {...register('email')} />
        </div>
      )}
      <SelectField label={t('support.category')} required error={e.category?.message}
        options={[{ value: '', label: t('support.chooseCategory') }, ...CATEGORIES.map((c) => ({ value: c, label: t(`support.categories.${c}`) }))]}
        {...register('category')} />
      <TextField label={t('support.subject')} required maxLength={150} error={e.subject?.message} {...register('subject')} />
      <TextAreaField label={t('support.message')} required rows={7} maxLength={5000} hint={t('support.messageHint')}
        error={e.message?.message} {...register('message')} />
      <div className="grid gap-x-4 gap-y-5 sm:grid-cols-2">
        <TextField label={t('support.orderNumber')} hint={t('support.optional')} maxLength={11} autoCapitalize="characters"
          error={e.orderNumber?.message} {...register('orderNumber')} />
        <SelectField label={t('support.store')} hint={t('support.optional')} error={e.storeId?.message}
          options={[{ value: '', label: t('support.noStore') }, ...options.stores.map((s) => ({ value: String(s.id), label: `${s.name}, ${s.city}` }))]}
          {...register('storeId')} />
      </div>
      <div>
        <AttachmentPicker files={files} onChange={setFiles} max={options.maxFiles} maxMb={options.maxFileMegabytes} />
      </div>
      {formError && <p role="alert" className="text-sm font-medium text-brick">{formError}</p>}
      <div>
        <Button type="submit" loading={formState.isSubmitting}>{submitLabel}</Button>
      </div>
    </form>
  );
}
