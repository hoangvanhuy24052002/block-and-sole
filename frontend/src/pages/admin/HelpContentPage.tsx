import { useState, type ReactNode } from 'react';
import { useSearchParams } from 'react-router';
import { useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { z } from 'zod';
import { useTranslation } from 'react-i18next';
import { ArrowDown, ArrowUp, Pencil, Plus, Trash2 } from 'lucide-react';
import { Badge } from '@/components/ui/Badge';
import { Button, IconButton } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { Checkbox, SelectField, TextAreaField, TextField } from '@/components/ui/Field';
import { Skeleton } from '@/components/ui/States';
import { toast } from '@/components/ui/toast-store';
import { AdminPageHeader, FormAlert, FrenchFields, LoadError, Panel } from '@/features/admin/components';
import { saveErrorMessage } from '@/features/admin/format';
import {
  useAdminFaq, useAdminFooterLinks, useDeleteFaq, useDeleteFooterLink, useOrderFaq, useOrderFooterLinks, useSaveFaq,
  useSaveFooterLink,
} from '@/features/admin/marketing/queries';
import {
  FAQ_TOPICS, FOOTER_COLUMNS, moveId, type FaqTopic, type FaqView, type FooterColumn, type FooterLinkView,
} from '@/features/admin/marketing/types';
import { applyServerErrors } from '@/features/auth/formErrors';

type Tab = 'faq' | 'footer';

/** FAQ entries (the /help/faq page) and the storefront footer links, each grouped and ordered. */
export function HelpContentPage() {
  const { t } = useTranslation();
  const [params, setParams] = useSearchParams();
  const tab: Tab = params.get('tab') === 'footer' ? 'footer' : 'faq';
  const tabs: Tab[] = ['faq', 'footer'];

  return (
    <div className="grid gap-6 [&>*]:min-w-0">
      <AdminPageHeader title={t('admin.help.title')} description={t('admin.help.intro')} />
      <div role="tablist" aria-label={t('admin.help.title')} className="flex gap-1 border-b border-line">
        {tabs.map((id) => (
          <button key={id} type="button" role="tab" id={`tab-${id}`} aria-selected={tab === id} aria-controls={`panel-${id}`}
            className="-mb-px border-b-2 border-transparent px-4 py-2 text-sm font-semibold text-steel aria-selected:border-ink aria-selected:text-ink"
            onClick={() => setParams(id === 'faq' ? {} : { tab: id })}>
            {t(`admin.help.tabs.${id}`)}
          </button>
        ))}
      </div>
      <div role="tabpanel" id={`panel-${tab}`} aria-labelledby={`tab-${tab}`}>
        {tab === 'faq' ? <FaqManager /> : <FooterManager />}
      </div>
    </div>
  );
}

/** One group (topic or column) of ordered rows with move, edit and delete buttons. */
function OrderedGroup<T extends { id: number; visible: boolean }>({ title, items, label, detail, busy, onMove, onEdit, onDelete }: {
  title: string; items: T[]; label: (item: T) => string; detail?: (item: T) => ReactNode; busy: boolean;
  onMove: (ids: number[]) => void; onEdit: (item: T) => void; onDelete: (item: T) => void;
}) {
  const { t } = useTranslation();
  const move = (index: number, by: -1 | 1) => onMove(moveId(items.map((item) => item.id), index, by));
  return (
    <Panel>
      <h2 className="border-b border-line px-4 py-3 text-base font-bold">{title}</h2>
      {items.length === 0 ? (
        <p className="px-4 py-3 text-sm text-steel">{t('admin.help.groupEmpty')}</p>
      ) : (
        <ol className="divide-y divide-line">
          {items.map((item, index) => (
            <li key={item.id} className="flex flex-wrap items-center gap-3 px-4 py-3">
              <div className="min-w-48 flex-1">
                <p className="font-semibold">{label(item)}</p>
                {detail && <p className="line-clamp-1 text-sm text-steel">{detail(item)}</p>}
              </div>
              {!item.visible && <Badge>{t('admin.help.hidden')}</Badge>}
              <div className="flex gap-1">
                <IconButton label={t('admin.homepage.moveUp', { name: label(item) })} disabled={index === 0 || busy}
                  onClick={() => move(index, -1)}>
                  <ArrowUp className="size-4" aria-hidden="true" />
                </IconButton>
                <IconButton label={t('admin.homepage.moveDown', { name: label(item) })} disabled={index === items.length - 1 || busy}
                  onClick={() => move(index, 1)}>
                  <ArrowDown className="size-4" aria-hidden="true" />
                </IconButton>
                <IconButton label={t('admin.editNamed', { name: label(item) })} onClick={() => onEdit(item)}>
                  <Pencil className="size-4" aria-hidden="true" />
                </IconButton>
                <IconButton label={t('admin.deleteNamed', { name: label(item) })} onClick={() => onDelete(item)}>
                  <Trash2 className="size-4" aria-hidden="true" />
                </IconButton>
              </div>
            </li>
          ))}
        </ol>
      )}
    </Panel>
  );
}

function ConfirmDelete({ open, name, pending, onConfirm, onClose }: {
  open: boolean; name: string; pending: boolean; onConfirm: () => void; onClose: () => void;
}) {
  const { t } = useTranslation();
  return (
    <Dialog open={open} onClose={onClose} title={t('admin.help.deleteTitle')} description={t('admin.help.deleteBody', { name })}
      footer={
        <div className="flex flex-wrap justify-end gap-3">
          <Button variant="ghost" onClick={onClose}>{t('common.cancel')}</Button>
          <Button variant="danger" loading={pending} onClick={onConfirm}>{t('admin.delete')}</Button>
        </div>
      }>
      <p className="text-sm text-steel">{t('admin.cannotUndo')}</p>
    </Dialog>
  );
}

const noAngles = (v: string) => !/[<>]/.test(v);

// --- FAQ -----------------------------------------------------------------------------------------

function FaqManager() {
  const { t } = useTranslation();
  const faq = useAdminFaq();
  const order = useOrderFaq();
  const remove = useDeleteFaq();
  const [editing, setEditing] = useState<FaqView | FaqTopic | null>(null);
  const [deleting, setDeleting] = useState<FaqView | null>(null);

  if (faq.isPending) return <Skeleton className="h-64 w-full" />;
  if (faq.isError) return <LoadError error={faq.error} onRetry={() => void faq.refetch()} />;

  return (
    <div className="grid gap-4">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <p className="text-sm text-steel">
          {t('admin.help.faqIntro')}{' '}
          <a href="/help/faq" target="_blank" rel="noopener noreferrer" className="font-semibold underline">
            {t('admin.help.viewFaq')}<span className="sr-only"> {t('admin.opensNewTab')}</span>
          </a>
        </p>
        <Button icon={<Plus className="size-4" aria-hidden="true" />} onClick={() => setEditing('ORDERS')}>
          {t('admin.help.addQuestion')}
        </Button>
      </div>
      {FAQ_TOPICS.map((topic) => (
        <OrderedGroup key={topic} title={t(`admin.help.topics.${topic}`)} items={faq.data.filter((f) => f.topic === topic)}
          label={(f) => f.question} detail={(f) => f.answer} busy={order.isPending}
          onMove={(ids) => order.mutate(ids, {
            onSuccess: () => toast.success(t('admin.homepage.moved')),
            onError: (error) => toast.error(saveErrorMessage(t, error)),
          })}
          onEdit={setEditing} onDelete={setDeleting} />
      ))}
      <Dialog open={editing !== null} onClose={() => setEditing(null)}
        title={typeof editing === 'object' && editing ? t('admin.help.editQuestion') : t('admin.help.addQuestion')}>
        {editing !== null && (
          <FaqForm key={typeof editing === 'string' ? 'new' : editing.id} entry={typeof editing === 'string' ? undefined : editing}
            onDone={() => setEditing(null)} />
        )}
      </Dialog>
      <ConfirmDelete open={deleting !== null} name={deleting?.question ?? ''} pending={remove.isPending}
        onClose={() => setDeleting(null)}
        onConfirm={() => deleting && remove.mutate(deleting, {
          onSuccess: () => { toast.success(t('admin.help.deleted')); setDeleting(null); },
          onError: (error) => toast.error(saveErrorMessage(t, error)),
        })} />
    </div>
  );
}

function FaqForm({ entry, onDone }: { entry?: FaqView; onDone: () => void }) {
  const { t } = useTranslation();
  const save = useSaveFaq();
  const [formError, setFormError] = useState<string | null>(null);
  const schema = z.object({
    topic: z.enum(FAQ_TOPICS),
    question: z.string().trim().min(1, t('auth.required')).max(200).refine(noAngles, t('admin.homepage.plainText')),
    answer: z.string().trim().min(1, t('auth.required')).max(4000).refine(noAngles, t('admin.homepage.plainText')),
    visible: z.boolean(),
    questionFr: z.string().trim().max(200).refine(noAngles, t('admin.homepage.plainText')),
    answerFr: z.string().trim().max(4000).refine(noAngles, t('admin.homepage.plainText')),
  });
  type Values = z.infer<typeof schema>;
  const { register, handleSubmit, formState, setError } = useForm<Values>({
    resolver: zodResolver(schema),
    defaultValues: {
      topic: entry?.topic ?? 'ORDERS', question: entry?.question ?? '', answer: entry?.answer ?? '',
      visible: entry?.visible ?? true, questionFr: entry?.questionFr ?? '', answerFr: entry?.answerFr ?? '',
    },
  });
  const e = formState.errors;
  const onSubmit = handleSubmit(async (v) => {
    setFormError(null);
    try {
      await save.mutateAsync({
        id: entry?.id,
        input: { ...v, questionFr: v.questionFr || undefined, answerFr: v.answerFr || undefined, version: entry?.version },
      });
      toast.success(t('admin.help.saved'));
      onDone();
    } catch (error) {
      const message = applyServerErrors(t, error, setError, ['topic', 'question', 'answer']);
      setFormError(message === null ? null : saveErrorMessage(t, error));
    }
  });
  return (
    <form noValidate onSubmit={onSubmit} className="grid gap-4">
      <FormAlert message={formError} />
      <SelectField label={t('admin.help.topic')} required error={e.topic?.message} {...register('topic')}
        options={FAQ_TOPICS.map((topic) => ({ value: topic, label: t(`admin.help.topics.${topic}`) }))} />
      <TextField label={t('admin.help.question')} required maxLength={200} error={e.question?.message} {...register('question')} />
      <TextAreaField label={t('admin.help.answer')} hint={t('admin.help.answerHint')} required rows={6}
        error={e.answer?.message} {...register('answer')} />
      <FrenchFields>
        <TextField lang="fr" label={t('admin.french.field', { label: t('admin.help.question') })} maxLength={200}
          error={e.questionFr?.message} {...register('questionFr')} />
        <TextAreaField lang="fr" label={t('admin.french.field', { label: t('admin.help.answer') })} rows={6}
          error={e.answerFr?.message} {...register('answerFr')} />
      </FrenchFields>
      <Checkbox label={t('admin.help.visibleLabel')} {...register('visible')} />
      <div className="flex flex-wrap gap-3 pt-2">
        <Button type="submit" loading={save.isPending}>{t('admin.save')}</Button>
        <Button variant="ghost" onClick={onDone}>{t('common.cancel')}</Button>
      </div>
    </form>
  );
}

// --- footer links --------------------------------------------------------------------------------

function FooterManager() {
  const { t } = useTranslation();
  const links = useAdminFooterLinks();
  const order = useOrderFooterLinks();
  const remove = useDeleteFooterLink();
  const [editing, setEditing] = useState<FooterLinkView | FooterColumn | null>(null);
  const [deleting, setDeleting] = useState<FooterLinkView | null>(null);

  if (links.isPending) return <Skeleton className="h-64 w-full" />;
  if (links.isError) return <LoadError error={links.error} onRetry={() => void links.refetch()} />;

  return (
    <div className="grid gap-4">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <p className="text-sm text-steel">{t('admin.help.footerIntro')}</p>
        <Button icon={<Plus className="size-4" aria-hidden="true" />} onClick={() => setEditing('HELP')}>
          {t('admin.help.addLink')}
        </Button>
      </div>
      <div className="grid gap-4 xl:grid-cols-3">
        {FOOTER_COLUMNS.map((column) => (
          <OrderedGroup key={column} title={t(`admin.help.columns.${column}`)}
            items={links.data.filter((link) => link.column === column)}
            label={(link) => link.label} detail={(link) => link.href} busy={order.isPending}
            onMove={(ids) => order.mutate(ids, {
              onSuccess: () => toast.success(t('admin.homepage.moved')),
              onError: (error) => toast.error(saveErrorMessage(t, error)),
            })}
            onEdit={setEditing} onDelete={setDeleting} />
        ))}
      </div>
      <Dialog open={editing !== null} onClose={() => setEditing(null)}
        title={typeof editing === 'object' && editing ? t('admin.help.editLink') : t('admin.help.addLink')}>
        {editing !== null && (
          <FooterLinkForm key={typeof editing === 'string' ? 'new' : editing.id}
            link={typeof editing === 'string' ? undefined : editing} onDone={() => setEditing(null)} />
        )}
      </Dialog>
      <ConfirmDelete open={deleting !== null} name={deleting?.label ?? ''} pending={remove.isPending}
        onClose={() => setDeleting(null)}
        onConfirm={() => deleting && remove.mutate(deleting, {
          onSuccess: () => { toast.success(t('admin.help.deleted')); setDeleting(null); },
          onError: (error) => toast.error(saveErrorMessage(t, error)),
        })} />
    </div>
  );
}

function FooterLinkForm({ link, onDone }: { link?: FooterLinkView; onDone: () => void }) {
  const { t } = useTranslation();
  const save = useSaveFooterLink();
  const [formError, setFormError] = useState<string | null>(null);
  const schema = z.object({
    column: z.enum(FOOTER_COLUMNS),
    label: z.string().trim().min(1, t('auth.required')).max(40).refine(noAngles, t('admin.homepage.plainText')),
    href: z.string().trim().min(1, t('auth.required')).max(300)
      .regex(/^(\/[A-Za-z0-9/_?=&.-]*|https:\/\/[^\s<>"]+)$/, t('admin.help.hrefFormat')),
    visible: z.boolean(),
    labelFr: z.string().trim().max(40).refine(noAngles, t('admin.homepage.plainText')),
  });
  type Values = z.infer<typeof schema>;
  const { register, handleSubmit, formState, setError } = useForm<Values>({
    resolver: zodResolver(schema),
    defaultValues: {
      column: link?.column ?? 'HELP', label: link?.label ?? '', href: link?.href ?? '', visible: link?.visible ?? true,
      labelFr: link?.labelFr ?? '',
    },
  });
  const e = formState.errors;
  const onSubmit = handleSubmit(async (v) => {
    setFormError(null);
    try {
      await save.mutateAsync({ id: link?.id, input: { ...v, labelFr: v.labelFr || undefined, version: link?.version } });
      toast.success(t('admin.help.saved'));
      onDone();
    } catch (error) {
      const message = applyServerErrors(t, error, setError, ['column', 'label', 'href']);
      setFormError(message === null ? null : saveErrorMessage(t, error));
    }
  });
  return (
    <form noValidate onSubmit={onSubmit} className="grid gap-4">
      <FormAlert message={formError} />
      <SelectField label={t('admin.help.column')} required error={e.column?.message} {...register('column')}
        options={FOOTER_COLUMNS.map((column) => ({ value: column, label: t(`admin.help.columns.${column}`) }))} />
      <TextField label={t('admin.help.linkLabel')} required maxLength={40} error={e.label?.message} {...register('label')} />
      <TextField label={t('admin.help.href')} hint={t('admin.help.hrefHint')} required maxLength={300}
        error={e.href?.message} {...register('href')} />
      <FrenchFields>
        <TextField lang="fr" label={t('admin.french.field', { label: t('admin.help.linkLabel') })} maxLength={40}
          error={e.labelFr?.message} {...register('labelFr')} />
      </FrenchFields>
      <Checkbox label={t('admin.help.visibleLabel')} {...register('visible')} />
      <div className="flex flex-wrap gap-3 pt-2">
        <Button type="submit" loading={save.isPending}>{t('admin.save')}</Button>
        <Button variant="ghost" onClick={onDone}>{t('common.cancel')}</Button>
      </div>
    </form>
  );
}
