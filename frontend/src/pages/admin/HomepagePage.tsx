import { useState } from 'react';
import { useForm, useWatch } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { z } from 'zod';
import { useTranslation } from 'react-i18next';
import type { TFunction } from 'i18next';
import { ArrowDown, ArrowUp, ExternalLink, LayoutTemplate, Pencil, Plus, Trash2 } from 'lucide-react';
import { Badge, type BadgeTone } from '@/components/ui/Badge';
import { Button, IconButton } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { Checkbox, TextAreaField, TextField } from '@/components/ui/Field';
import { EmptyState, Skeleton } from '@/components/ui/States';
import { toast } from '@/components/ui/toast-store';
import { AdminPageHeader, FormAlert, LoadError, Panel, FrenchFields } from '@/features/admin/components';
import { formatDateTime, saveErrorMessage } from '@/features/admin/format';
import {
  useDeleteSection, useMediaLibrary, useOrderSections, useSaveSection, useSections, useUploadMedia,
} from '@/features/admin/marketing/queries';
import {
  CAMPAIGN_TYPES, isRail, moveId, type MediaView, type SectionStatus, type SectionType, type SectionView,
} from '@/features/admin/marketing/types';
import { fromLocalInput, IMAGE_RULES, precheckImage, toLocalInput } from '@/features/admin/products/options';
import { applyServerErrors } from '@/features/auth/formErrors';

const STATUS_TONES: Record<SectionStatus, BadgeTone> = { LIVE: 'success', SCHEDULED: 'accent', ENDED: 'neutral', HIDDEN: 'neutral' };

function schedule(t: TFunction, section: SectionView): string | null {
  if (section.startsAt && section.endsAt) {
    return t('admin.offers.between', { from: formatDateTime(section.startsAt), to: formatDateTime(section.endsAt) });
  }
  if (section.startsAt) return t('admin.offers.from', { date: formatDateTime(section.startsAt) });
  if (section.endsAt) return t('admin.offers.until', { date: formatDateTime(section.endsAt) });
  return null;
}

/** Homepage sections in page order: campaign blocks (hero, editorial, banner) and the product lists. */
export function HomepagePage() {
  const { t } = useTranslation();
  const sections = useSections();
  const reorder = useOrderSections();
  const [editing, setEditing] = useState<SectionView | SectionType | null>(null);
  const [adding, setAdding] = useState(false);
  const [deleting, setDeleting] = useState<SectionView | null>(null);
  const hasHero = sections.data?.some((s) => s.type === 'HERO') ?? false;

  const move = (index: number, by: -1 | 1) => {
    if (!sections.data) return;
    reorder.mutate(moveId(sections.data.map((s) => s.id), index, by), {
      onSuccess: () => toast.success(t('admin.homepage.moved')),
      onError: (error) => toast.error(saveErrorMessage(t, error)),
    });
  };

  return (
    <div className="grid gap-6 [&>*]:min-w-0">
      <AdminPageHeader
        title={t('admin.homepage.title')}
        description={t('admin.homepage.intro')}
        actions={
          <>
            <a href="/" target="_blank" rel="noopener noreferrer"
              className="inline-flex items-center gap-1 text-sm font-semibold underline underline-offset-2">
              {t('admin.homepage.preview')} <ExternalLink className="size-4" aria-hidden="true" />
              <span className="sr-only">{t('admin.opensNewTab')}</span>
            </a>
            <Button icon={<Plus className="size-4" aria-hidden="true" />} onClick={() => setAdding(true)}>
              {t('admin.homepage.add')}
            </Button>
          </>
        }
      />

      <Panel>
        {sections.isPending ? (
          <div aria-busy="true" className="grid gap-2 p-4">
            {[0, 1, 2, 3].map((n) => <Skeleton key={n} className="h-14 w-full" />)}
          </div>
        ) : sections.isError ? (
          <LoadError error={sections.error} onRetry={() => void sections.refetch()} />
        ) : sections.data.length === 0 ? (
          <EmptyState icon={<LayoutTemplate className="size-8" aria-hidden="true" />} title={t('admin.homepage.empty')} />
        ) : (
          <ol className="divide-y divide-line" aria-label={t('admin.homepage.order')}>
            {sections.data.map((section, index) => (
              <li key={section.id} className="flex flex-wrap items-center gap-3 px-4 py-3">
                <span className="w-6 text-right text-sm font-semibold text-steel tabular-nums">{index + 1}</span>
                {section.primary ? (
                  <img src={section.primary.url} alt="" className="size-12 rounded-control object-cover" />
                ) : (
                  <span aria-hidden="true" className="grid size-12 place-items-center rounded-control bg-offwhite text-steel">
                    <LayoutTemplate className="size-5" />
                  </span>
                )}
                <div className="min-w-48 flex-1">
                  <p className="font-semibold">{section.headline}</p>
                  <p className="flex flex-wrap items-center gap-2 text-sm text-steel">
                    {t(`admin.homepage.types.${section.type}`)}
                    {schedule(t, section) && <span>· {schedule(t, section)}</span>}
                  </p>
                </div>
                <Badge tone={STATUS_TONES[section.status]}>{t(`admin.homepage.status.${section.status}`)}</Badge>
                <div className="flex gap-1">
                  <IconButton label={t('admin.homepage.moveUp', { name: section.headline })} disabled={index === 0 || reorder.isPending}
                    onClick={() => move(index, -1)}>
                    <ArrowUp className="size-4" aria-hidden="true" />
                  </IconButton>
                  <IconButton label={t('admin.homepage.moveDown', { name: section.headline })}
                    disabled={index === sections.data.length - 1 || reorder.isPending} onClick={() => move(index, 1)}>
                    <ArrowDown className="size-4" aria-hidden="true" />
                  </IconButton>
                  <IconButton label={t('admin.editNamed', { name: section.headline })} onClick={() => setEditing(section)}>
                    <Pencil className="size-4" aria-hidden="true" />
                  </IconButton>
                  {section.deletable && (
                    <IconButton label={t('admin.deleteNamed', { name: section.headline })} onClick={() => setDeleting(section)}>
                      <Trash2 className="size-4" aria-hidden="true" />
                    </IconButton>
                  )}
                </div>
              </li>
            ))}
          </ol>
        )}
      </Panel>
      <p className="text-sm text-steel">{t('admin.homepage.railsNote')}</p>

      <Dialog open={adding} onClose={() => setAdding(false)} title={t('admin.homepage.addTitle')}
        description={t('admin.homepage.addIntro')}>
        <ul className="grid gap-2">
          {CAMPAIGN_TYPES.map((type) => (
            <li key={type}>
              <button type="button" disabled={type === 'HERO' && hasHero}
                className="grid w-full gap-0.5 rounded-control border border-line p-3 text-left hover:border-ink disabled:cursor-not-allowed disabled:opacity-50"
                onClick={() => { setAdding(false); setEditing(type); }}>
                <span className="font-semibold">{t(`admin.homepage.types.${type}`)}</span>
                <span className="text-sm text-steel">
                  {type === 'HERO' && hasHero ? t('admin.homepage.oneHero') : t(`admin.homepage.typeHints.${type}`)}
                </span>
              </button>
            </li>
          ))}
        </ul>
      </Dialog>

      <Dialog
        open={editing !== null}
        onClose={() => setEditing(null)}
        title={typeof editing === 'string' || editing === null
          ? t('admin.homepage.newTitle', { type: editing ? t(`admin.homepage.types.${editing}`) : '' })
          : t('admin.homepage.editTitle', { type: t(`admin.homepage.types.${editing.type}`) })}
      >
        {editing !== null && (
          <SectionForm
            key={typeof editing === 'string' ? editing : editing.id}
            section={typeof editing === 'string' ? undefined : editing}
            type={typeof editing === 'string' ? editing : editing.type}
            onDone={() => setEditing(null)}
          />
        )}
      </Dialog>
      <DeleteSectionDialog section={deleting} onClose={() => setDeleting(null)} />
    </div>
  );
}

function SectionForm({ section, type, onDone }: { section?: SectionView; type: SectionType; onDone: () => void }) {
  const { t } = useTranslation();
  const save = useSaveSection();
  const [formError, setFormError] = useState<string | null>(null);
  const [photo, setPhoto] = useState<MediaView | undefined>(section?.primary);
  const rail = isRail(type);
  const hero = type === 'HERO';
  const withPhoto = hero || type === 'EDITORIAL';
  const noAngles = (v: string) => !/[<>]/.test(v);
  const text = (max: number) => z.string().trim().max(max).refine(noAngles, t('admin.homepage.plainText'));
  const schema = z.object({
    eyebrow: text(80),
    headline: text(120).pipe(z.string().min(1, t('auth.required'))),
    verticalText: text(80),
    panelTitle: text(60),
    body: text(400),
    ctaLabel: text(40),
    ctaHref: z.string().trim().max(300)
      .refine((v) => v === '' || /^\/(?!\/)[A-Za-z0-9/_?=&.-]*$/.test(v), t('admin.homepage.ctaHrefFormat')),
    visible: z.boolean(),
    startsAt: z.string(),
    endsAt: z.string(),
    eyebrowFr: text(80),
    headlineFr: text(120),
    verticalTextFr: text(80),
    panelTitleFr: text(60),
    bodyFr: text(400),
    ctaLabelFr: text(40),
  }).superRefine((v, ctx) => {
    if ((v.ctaLabel === '') !== (v.ctaHref === '')) {
      ctx.addIssue({ code: 'custom', path: [v.ctaLabel ? 'ctaHref' : 'ctaLabel'], message: t('admin.homepage.ctaBoth') });
    }
    if (v.startsAt && v.endsAt && new Date(v.endsAt) <= new Date(v.startsAt)) {
      ctx.addIssue({ code: 'custom', path: ['endsAt'], message: t('admin.offers.endAfterStart') });
    }
  });
  type Values = z.infer<typeof schema>;
  const { register, handleSubmit, formState, setError, control } = useForm<Values>({
    resolver: zodResolver(schema),
    defaultValues: {
      eyebrow: section?.eyebrow ?? '',
      headline: section?.headline ?? '',
      verticalText: section?.verticalText ?? '',
      panelTitle: section?.panelTitle ?? '',
      body: section?.body ?? '',
      ctaLabel: section?.ctaLabel ?? '',
      ctaHref: section?.ctaHref ?? '',
      visible: section?.visible ?? true,
      startsAt: toLocalInput(section?.startsAt),
      endsAt: toLocalInput(section?.endsAt),
      eyebrowFr: section?.fr?.eyebrow ?? '',
      headlineFr: section?.fr?.headline ?? '',
      verticalTextFr: section?.fr?.verticalText ?? '',
      panelTitleFr: section?.fr?.panelTitle ?? '',
      bodyFr: section?.fr?.body ?? '',
      ctaLabelFr: section?.fr?.ctaLabel ?? '',
    },
  });
  const e = formState.errors;
  const visible = useWatch({ control, name: 'visible' });
  const blank = (v: string) => (v.trim() === '' ? undefined : v.trim());

  const onSubmit = handleSubmit(async (v) => {
    setFormError(null);
    try {
      await save.mutateAsync({
        id: section?.id,
        input: {
          type,
          visible: v.visible,
          startsAt: fromLocalInput(v.startsAt) ?? undefined,
          endsAt: fromLocalInput(v.endsAt) ?? undefined,
          eyebrow: blank(v.eyebrow),
          headline: v.headline.trim(),
          verticalText: blank(v.verticalText),
          panelTitle: blank(v.panelTitle),
          body: blank(v.body),
          ctaLabel: blank(v.ctaLabel),
          ctaHref: blank(v.ctaHref),
          primaryAssetId: withPhoto ? photo?.id : undefined,
          version: section?.version,
          fr: {
            eyebrow: blank(v.eyebrowFr),
            headline: blank(v.headlineFr),
            verticalText: blank(v.verticalTextFr),
            panelTitle: blank(v.panelTitleFr),
            body: blank(v.bodyFr),
            ctaLabel: blank(v.ctaLabelFr),
          },
        },
      });
      toast.success(t('admin.homepage.saved', { name: v.headline.trim() }));
      onDone();
    } catch (error) {
      const message = applyServerErrors(t, error, setError,
        ['eyebrow', 'headline', 'verticalText', 'panelTitle', 'body', 'ctaLabel', 'ctaHref', 'endsAt']);
      setFormError(message === null ? null : saveErrorMessage(t, error));
    }
  });

  return (
    <div className="grid gap-4">
      <form noValidate onSubmit={onSubmit} className="grid gap-4">
        <FormAlert message={formError} />
        {rail && <p className="rounded-control bg-offwhite p-3 text-sm text-steel">{t('admin.homepage.railHint')}</p>}
        {!rail && type !== 'BANNER' && (
          <TextField label={t('admin.homepage.eyebrow')} hint={t('admin.homepage.eyebrowHint')} error={e.eyebrow?.message}
            {...register('eyebrow')} />
        )}
        <TextField label={rail ? t('admin.homepage.railTitle') : t('admin.homepage.headline')} required
          error={e.headline?.message} {...register('headline')} />
        {hero && (
          <div className="grid gap-4 sm:grid-cols-2">
            <TextField label={t('admin.homepage.verticalText')} hint={t('admin.homepage.verticalHint')}
              error={e.verticalText?.message} {...register('verticalText')} />
            <TextField label={t('admin.homepage.panelTitle')} hint={t('admin.homepage.panelHint')}
              error={e.panelTitle?.message} {...register('panelTitle')} />
          </div>
        )}
        <TextAreaField label={rail ? t('admin.homepage.railIntro') : t('admin.homepage.body')} rows={3}
          error={e.body?.message} {...register('body')} />
        {!rail && (
          <div className="grid gap-4 sm:grid-cols-2">
            <TextField label={t('admin.homepage.ctaLabel')} error={e.ctaLabel?.message} {...register('ctaLabel')} />
            <TextField label={t('admin.homepage.ctaHref')} hint={t('admin.homepage.ctaHrefHint')} error={e.ctaHref?.message}
              {...register('ctaHref')} />
          </div>
        )}
        <FrenchFields>
          {!rail && type !== 'BANNER' && (
            <TextField lang="fr" label={t('admin.french.field', { label: t('admin.homepage.eyebrow') })}
              error={e.eyebrowFr?.message} {...register('eyebrowFr')} />
          )}
          <TextField lang="fr"
            label={t('admin.french.field', { label: rail ? t('admin.homepage.railTitle') : t('admin.homepage.headline') })}
            error={e.headlineFr?.message} {...register('headlineFr')} />
          {hero && (
            <div className="grid gap-4 sm:grid-cols-2">
              <TextField lang="fr" label={t('admin.french.field', { label: t('admin.homepage.verticalText') })}
                error={e.verticalTextFr?.message} {...register('verticalTextFr')} />
              <TextField lang="fr" label={t('admin.french.field', { label: t('admin.homepage.panelTitle') })}
                error={e.panelTitleFr?.message} {...register('panelTitleFr')} />
            </div>
          )}
          <TextAreaField lang="fr" rows={3}
            label={t('admin.french.field', { label: rail ? t('admin.homepage.railIntro') : t('admin.homepage.body') })}
            error={e.bodyFr?.message} {...register('bodyFr')} />
          {!rail && (
            <TextField lang="fr" label={t('admin.french.field', { label: t('admin.homepage.ctaLabel') })}
              error={e.ctaLabelFr?.message} {...register('ctaLabelFr')} />
          )}
        </FrenchFields>
        <fieldset className="grid gap-3 rounded-control border border-line p-3">
          <legend className="px-1 text-sm font-semibold">{t('admin.homepage.when')}</legend>
          <Checkbox label={t('admin.homepage.visibleLabel')} {...register('visible')} />
          {visible && (
            <div className="grid gap-4 sm:grid-cols-2">
              <TextField label={t('admin.offers.startsAt')} hint={t('admin.storeTime')} type="datetime-local" error={e.startsAt?.message} {...register('startsAt')} />
              <TextField label={t('admin.offers.endsAt')} hint={t('admin.storeTime')} type="datetime-local" error={e.endsAt?.message} {...register('endsAt')} />
            </div>
          )}
        </fieldset>
        {withPhoto && <PhotoChooser photo={photo} onChange={setPhoto} />}
        <div className="flex flex-wrap gap-3 pt-2">
          <Button type="submit" loading={save.isPending}>{t('admin.save')}</Button>
          <Button variant="ghost" onClick={onDone}>{t('common.cancel')}</Button>
        </div>
      </form>
    </div>
  );
}

/** The section's photo: pick one from the library or upload a new one with its licence. */
function PhotoChooser({ photo, onChange }: { photo: MediaView | undefined; onChange: (photo: MediaView | undefined) => void }) {
  const { t } = useTranslation();
  const [open, setOpen] = useState<'library' | 'upload' | null>(null);
  const library = useMediaLibrary(open === 'library');

  return (
    <fieldset className="grid gap-3 rounded-control border border-line p-3">
      <legend className="px-1 text-sm font-semibold">{t('admin.homepage.photo')}</legend>
      {photo ? (
        <div className="flex flex-wrap items-center gap-3">
          <img src={photo.url} alt={photo.alt} className="h-20 w-28 rounded-control object-cover" />
          <div className="min-w-40 flex-1 text-sm">
            <p>{photo.alt}</p>
            <p className="text-steel">{t('admin.homepage.licenceLine', { source: photo.source, licence: photo.licence })}</p>
          </div>
          <Button variant="ghost" size="sm" onClick={() => onChange(undefined)}>{t('admin.homepage.removePhoto')}</Button>
        </div>
      ) : (
        <p className="text-sm text-steel">{t('admin.homepage.noPhoto')}</p>
      )}
      <div className="flex flex-wrap gap-2">
        <Button variant="secondary" size="sm" aria-expanded={open === 'library'}
          onClick={() => setOpen(open === 'library' ? null : 'library')}>
          {t('admin.homepage.fromLibrary')}
        </Button>
        <Button variant="secondary" size="sm" aria-expanded={open === 'upload'}
          onClick={() => setOpen(open === 'upload' ? null : 'upload')}>
          {t('admin.homepage.uploadNew')}
        </Button>
      </div>
      {open === 'library' && (
        library.isPending ? <Skeleton className="h-24 w-full" />
          : library.isError ? <LoadError error={library.error} onRetry={() => void library.refetch()} />
            : library.data.length === 0 ? <p className="text-sm text-steel">{t('admin.homepage.libraryEmpty')}</p>
              : (
                <ul className="grid grid-cols-3 gap-2 sm:grid-cols-4" aria-label={t('admin.homepage.library')}>
                  {library.data.map((media) => (
                    <li key={media.id}>
                      <button type="button" aria-pressed={photo?.id === media.id}
                        className="block w-full overflow-hidden rounded-control ring-ink aria-pressed:ring-2"
                        onClick={() => { onChange(media); setOpen(null); }}>
                        <img src={media.url} alt={media.alt} className="aspect-[4/3] w-full object-cover" />
                      </button>
                    </li>
                  ))}
                </ul>
              )
      )}
      {open === 'upload' && <UploadPhoto onDone={(media) => { onChange(media); setOpen(null); }} />}
    </fieldset>
  );
}

function UploadPhoto({ onDone }: { onDone: (media: MediaView) => void }) {
  const { t } = useTranslation();
  const upload = useUploadMedia();
  const [file, setFile] = useState<File | null>(null);
  const [fields, setFields] = useState({ alt: '', source: '', licence: '', credit: '', creditUrl: '' });
  const [errors, setErrors] = useState<Partial<Record<keyof typeof fields | 'file', string>>>({});
  const [progress, setProgress] = useState(0);
  const set = (key: keyof typeof fields) => (event: { target: { value: string } }) =>
    setFields((prev) => ({ ...prev, [key]: event.target.value }));

  const submit = () => {
    const next: typeof errors = {};
    if (!file) next.file = t('admin.homepage.chooseFile');
    for (const key of ['alt', 'source', 'licence'] as const) {
      if (!fields[key].trim()) next[key] = t('auth.required');
    }
    if (fields.creditUrl.trim() && !/^https:\/\/\S+$/.test(fields.creditUrl.trim())) next.creditUrl = t('admin.homepage.httpsOnly');
    setErrors(next);
    if (Object.keys(next).length > 0 || !file) return;
    setProgress(0);
    upload.mutate({
      upload: {
        file, alt: fields.alt.trim(), source: fields.source.trim(), licence: fields.licence.trim(),
        credit: fields.credit.trim() || undefined, creditUrl: fields.creditUrl.trim() || undefined,
      },
      onProgress: setProgress,
    }, {
      onSuccess: (media) => { toast.success(t('admin.homepage.uploaded')); onDone(media); },
      onError: (error) => setErrors({ file: saveErrorMessage(t, error) }),
    });
  };

  return (
    <div className="grid gap-3 border-t border-line pt-3">
      <label className="grid gap-1.5 text-sm font-semibold">
        {t('admin.homepage.file')}
        <input type="file" accept={IMAGE_RULES.types.join(',')} className="text-sm font-normal"
          aria-invalid={errors.file ? true : undefined}
          onChange={(event) => {
            const chosen = event.target.files?.[0] ?? null;
            const problem = chosen ? precheckImage(chosen) : null;
            if (problem) { setErrors({ file: t(problem) }); event.target.value = ''; setFile(null); return; }
            setErrors({});
            setFile(chosen);
          }} />
      </label>
      {errors.file && <p role="alert" className="text-sm font-medium text-brick">{errors.file}</p>}
      <p className="text-sm text-steel">{t('admin.homepage.photoRules')}</p>
      <TextField label={t('admin.homepage.alt')} hint={t('admin.homepage.altHint')} required maxLength={200}
        error={errors.alt} value={fields.alt} onChange={set('alt')} />
      <div className="grid gap-4 sm:grid-cols-2">
        <TextField label={t('admin.homepage.source')} hint={t('admin.homepage.sourceHint')} required maxLength={200}
          error={errors.source} value={fields.source} onChange={set('source')} />
        <TextField label={t('admin.homepage.licence')} hint={t('admin.homepage.licenceHint')} required maxLength={200}
          error={errors.licence} value={fields.licence} onChange={set('licence')} />
        <TextField label={t('admin.homepage.credit')} maxLength={120} value={fields.credit} onChange={set('credit')} />
        <TextField label={t('admin.homepage.creditUrl')} type="url" maxLength={300} error={errors.creditUrl}
          value={fields.creditUrl} onChange={set('creditUrl')} />
      </div>
      <div className="flex flex-wrap items-center gap-3">
        <Button variant="secondary" loading={upload.isPending} onClick={submit}>{t('admin.homepage.upload')}</Button>
        {upload.isPending && <span className="text-sm text-steel" aria-live="polite">{Math.round(progress * 100)}%</span>}
      </div>
    </div>
  );
}

function DeleteSectionDialog({ section, onClose }: { section: SectionView | null; onClose: () => void }) {
  const { t } = useTranslation();
  const remove = useDeleteSection();
  return (
    <Dialog
      open={section !== null}
      onClose={onClose}
      title={t('admin.homepage.deleteTitle')}
      description={section ? t('admin.homepage.deleteBody', { name: section.headline }) : undefined}
      footer={
        <div className="flex flex-wrap justify-end gap-3">
          <Button variant="ghost" onClick={onClose}>{t('common.cancel')}</Button>
          <Button variant="danger" loading={remove.isPending} onClick={() =>
            section && remove.mutate(section, {
              onSuccess: () => { toast.success(t('admin.homepage.deleted', { name: section.headline })); onClose(); },
              onError: (error) => toast.error(saveErrorMessage(t, error)),
            })}>
            {t('admin.delete')}
          </Button>
        </div>
      }
    >
      <p className="text-sm text-steel">{t('admin.cannotUndo')}</p>
    </Dialog>
  );
}

