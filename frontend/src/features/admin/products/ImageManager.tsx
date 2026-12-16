import { useEffect, useRef, useState, type DragEvent } from 'react';
import { useTranslation } from 'react-i18next';
import {
  ArrowLeft, ArrowRight, Copy, ImageUp, Pencil, RefreshCw, RotateCcw, Star, Trash2, X, ZoomIn,
} from 'lucide-react';
import { Badge } from '@/components/ui/Badge';
import { Button, IconButton } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { Checkbox, SelectField, TextAreaField, TextField } from '@/components/ui/Field';
import { toast } from '@/components/ui/toast-store';
import { cn } from '@/lib/cn';
import { FormAlert } from '../components';
import { saveErrorMessage } from '../format';
import { useImageUpload, useProductAction } from '../productQueries';
import type { AdminColourway, AdminImage, AdminProduct, ImageType } from '../types';
import { IMAGE_RULES, IMAGE_TYPES, isLive, moveItem, precheckImage } from './options';

interface QueuedFile {
  key: string;
  file: File;
  preview: string;
  progress: number;
  state: 'waiting' | 'uploading' | 'failed';
  error?: string;
}

let nextKey = 0;

/**
 * Photos of one colour. Files go to the server one at a time (it checks every file again); the order,
 * primary photo and details save at once and are recorded in the audit log.
 */
export function ImageManager({ product, colour }: { product: AdminProduct; colour: AdminColourway }) {
  const { t } = useTranslation();
  const upload = useImageUpload();
  const action = useProductAction();
  const picker = useRef<HTMLInputElement>(null);
  const replacer = useRef<HTMLInputElement>(null);
  const [queue, setQueue] = useState<QueuedFile[]>([]);
  const [dragOver, setDragOver] = useState(false);
  const [dragging, setDragging] = useState<number | null>(null);
  const [zoom, setZoom] = useState<AdminImage | null>(null);
  const [editing, setEditing] = useState<AdminImage | null>(null);
  const [deleting, setDeleting] = useState<AdminImage | null>(null);
  const [transferring, setTransferring] = useState<AdminImage | null>(null);
  const [replacing, setReplacing] = useState<AdminImage | null>(null);
  const [announcement, setAnnouncement] = useState('');
  const images = colour.images;
  const protectedPrimary = isLive(product.status) && colour.active;
  const room = IMAGE_RULES.maxPerColour - images.length - queue.filter((q) => q.state !== 'failed').length;

  // Uploads run one after another, so positions and the first-photo-becomes-primary rule stay predictable.
  const busy = queue.some((q) => q.state === 'uploading');
  const waiting = queue.find((q) => q.state === 'waiting');
  useEffect(() => {
    if (busy || !waiting) return;
    const item = waiting;
    const set = (patch: Partial<QueuedFile>) => setQueue((all) => all.map((q) => (q.key === item.key ? { ...q, ...patch } : q)));
    set({ state: 'uploading', progress: 0, error: undefined });
    upload.mutate(
      { colourwayId: colour.id, file: item.file, onProgress: (progress) => set({ progress }) },
      {
        onSuccess: () => {
          URL.revokeObjectURL(item.preview);
          setQueue((all) => all.filter((q) => q.key !== item.key));
          setAnnouncement(t('admin.images.uploaded', { name: item.file.name }));
        },
        onError: (error) => set({ state: 'failed', error: saveErrorMessage(t, error) }),
      },
    );
  }, [busy, waiting, upload, colour.id, t]);

  // Free the local previews if the admin leaves the page mid-upload.
  const queueRef = useRef(queue);
  useEffect(() => { queueRef.current = queue; }, [queue]);
  useEffect(() => () => queueRef.current.forEach((q) => URL.revokeObjectURL(q.preview)), []);

  const addFiles = (files: FileList | File[]) => {
    const list = Array.from(files);
    const accepted: QueuedFile[] = [];
    let skipped = 0;
    for (const file of list) {
      const problem = precheckImage(file);
      if (problem) {
        toast.error(`${file.name}: ${t(problem)}`);
        continue;
      }
      if (accepted.length >= room) {
        skipped += 1;
        continue;
      }
      accepted.push({ key: `f${nextKey++}`, file, preview: URL.createObjectURL(file), progress: 0, state: 'waiting' });
    }
    if (skipped > 0) toast.error(t('admin.images.limit', { count: IMAGE_RULES.maxPerColour }));
    if (accepted.length > 0) setQueue((all) => [...all, ...accepted]);
  };

  const onDrop = (event: DragEvent) => {
    event.preventDefault();
    setDragOver(false);
    if (event.dataTransfer.files.length > 0) addFiles(event.dataTransfer.files);
  };

  const reorder = (from: number, to: number) => {
    if (from === to || to < 0 || to >= images.length) return;
    const ids = moveItem(images, from, to).map((image) => image.id);
    action.mutate({ kind: 'reorder', colourwayId: colour.id, imageIds: ids }, {
      onSuccess: () => setAnnouncement(t('admin.images.moved', { position: to + 1, total: images.length })),
      onError: (error) => toast.error(saveErrorMessage(t, error)),
    });
  };

  const run = (input: Parameters<typeof action.mutate>[0], success: string) =>
    action.mutate(input, {
      onSuccess: () => toast.success(success),
      onError: (error) => toast.error(saveErrorMessage(t, error)),
    });

  return (
    <div className="grid gap-4">
      <p className="sr-only" aria-live="polite">{announcement}</p>
      <input ref={picker} type="file" multiple accept={IMAGE_RULES.types.join(',')} className="sr-only" tabIndex={-1} aria-hidden="true"
        onChange={(e) => { if (e.target.files) addFiles(e.target.files); e.target.value = ''; }} />
      <input ref={replacer} type="file" accept={IMAGE_RULES.types.join(',')} className="sr-only" tabIndex={-1} aria-hidden="true"
        onChange={(e) => {
          const file = e.target.files?.[0];
          e.target.value = '';
          const target = replacing;
          setReplacing(null);
          if (!file || !target) return;
          const problem = precheckImage(file);
          if (problem) { toast.error(t(problem)); return; }
          upload.mutate({ colourwayId: colour.id, replaceId: target.id, file }, {
            onSuccess: () => toast.success(t('admin.images.replaced')),
            onError: (error) => toast.error(saveErrorMessage(t, error)),
          });
        }} />

      {room > 0 && (
        <div
          onDragOver={(e) => { if (e.dataTransfer.types.includes('Files')) { e.preventDefault(); setDragOver(true); } }}
          onDragLeave={() => setDragOver(false)}
          onDrop={onDrop}
          className={cn('grid place-items-center gap-3 rounded-card border-2 border-dashed p-6 text-center transition-colors',
            dragOver ? 'border-ink bg-curb-soft' : 'border-line')}
        >
          <ImageUp className="size-8 text-steel" aria-hidden="true" />
          <p className="text-sm">{t('admin.images.dropHere')}</p>
          <Button variant="secondary" onClick={() => picker.current?.click()}>{t('admin.images.choose')}</Button>
          <p className="text-xs text-steel">{t('admin.images.rules', { count: IMAGE_RULES.maxPerColour })}</p>
        </div>
      )}

      {queue.length > 0 && (
        <ul className="grid gap-2" aria-label={t('admin.images.queue')}>
          {queue.map((item) => (
            <li key={item.key} className="flex items-center gap-3 rounded-control border border-line p-2">
              <img src={item.preview} alt="" className="size-14 shrink-0 rounded-control bg-offwhite object-contain" />
              <div className="min-w-0 flex-1">
                <p className="truncate text-sm font-semibold">{item.file.name}</p>
                {item.state === 'failed' ? (
                  <p className="text-sm text-brick" role="alert">{item.error}</p>
                ) : (
                  <div className="mt-1 h-1.5 overflow-hidden rounded-full bg-offwhite" role="progressbar"
                    aria-label={t('admin.images.progress', { name: item.file.name })}
                    aria-valuemin={0} aria-valuemax={100} aria-valuenow={Math.round(item.progress * 100)}>
                    <div className="h-full bg-ink transition-[width]" style={{ width: `${Math.round(item.progress * 100)}%` }} />
                  </div>
                )}
              </div>
              {item.state === 'failed' && (
                <IconButton label={t('admin.images.retry', { name: item.file.name })}
                  onClick={() => setQueue((all) => all.map((q) => (q.key === item.key ? { ...q, state: 'waiting' } : q)))}>
                  <RotateCcw className="size-4" aria-hidden="true" />
                </IconButton>
              )}
              {item.state !== 'uploading' && (
                <IconButton label={t('admin.images.removeFromQueue', { name: item.file.name })}
                  onClick={() => { URL.revokeObjectURL(item.preview); setQueue((all) => all.filter((q) => q.key !== item.key)); }}>
                  <X className="size-4" aria-hidden="true" />
                </IconButton>
              )}
            </li>
          ))}
        </ul>
      )}

      {images.length === 0 ? (
        <p className="text-sm text-steel">{t('admin.images.none')}</p>
      ) : (
        <>
          <p className="text-sm text-steel">{t('admin.images.orderHint')}</p>
          <ol className="grid gap-3 sm:grid-cols-2 lg:grid-cols-3" aria-label={t('admin.images.gallery', { name: colour.name })}>
            {images.map((image, index) => (
              <li
                key={image.id}
                draggable
                onDragStart={(e) => { setDragging(index); e.dataTransfer.effectAllowed = 'move'; }}
                onDragEnd={() => setDragging(null)}
                onDragOver={(e) => { if (dragging !== null) e.preventDefault(); }}
                onDrop={(e) => { e.preventDefault(); if (dragging !== null) reorder(dragging, index); setDragging(null); }}
                className={cn('grid gap-2 rounded-control border bg-paper p-2', dragging === index ? 'opacity-50' : '',
                  image.primary ? 'border-ink' : 'border-line')}
              >
                <button type="button" onClick={() => setZoom(image)} className="group relative block aspect-square overflow-hidden rounded-control bg-offwhite"
                  aria-label={t('admin.images.zoom', { position: index + 1 })}>
                  {image.status === 'READY' ? (
                    <img src={image.thumbnailUrl} alt="" loading="lazy" className="size-full object-contain" />
                  ) : (
                    <span className="grid size-full place-items-center p-3 text-sm text-steel">{t(`admin.images.status.${image.status}`)}</span>
                  )}
                  <ZoomIn className="absolute right-2 top-2 size-5 text-ink opacity-0 group-hover:opacity-100 group-focus-visible:opacity-100" aria-hidden="true" />
                </button>
                <div className="flex flex-wrap gap-1.5">
                  <Badge tone="neutral">{index + 1}. {t(`admin.imageType.${image.type}`)}</Badge>
                  {image.primary && <Badge tone="accent">{t('admin.images.primary')}</Badge>}
                  {!image.altText && <Badge tone="sale">{t('admin.images.noAlt')}</Badge>}
                  {image.status === 'FAILED' && <Badge tone="sale">{t('admin.images.status.FAILED')}</Badge>}
                </div>
                <p className="line-clamp-2 min-h-10 text-sm text-steel">{image.altText || t('admin.images.altMissingText')}</p>
                <div className="flex flex-wrap gap-0.5">
                  <IconButton label={t('admin.images.moveEarlier', { position: index + 1 })} disabled={index === 0 || action.isPending}
                    onClick={() => reorder(index, index - 1)}>
                    <ArrowLeft className="size-4" aria-hidden="true" />
                  </IconButton>
                  <IconButton label={t('admin.images.moveLater', { position: index + 1 })} disabled={index === images.length - 1 || action.isPending}
                    onClick={() => reorder(index, index + 1)}>
                    <ArrowRight className="size-4" aria-hidden="true" />
                  </IconButton>
                  {!image.primary && image.status === 'READY' && (
                    <IconButton label={t('admin.images.makePrimary', { position: index + 1 })}
                      onClick={() => run({ kind: 'primary', id: image.id }, t('admin.images.primarySet'))}>
                      <Star className="size-4" aria-hidden="true" />
                    </IconButton>
                  )}
                  <IconButton label={t('admin.images.edit', { position: index + 1 })} onClick={() => setEditing(image)}>
                    <Pencil className="size-4" aria-hidden="true" />
                  </IconButton>
                  <IconButton label={t('admin.images.replace', { position: index + 1 })}
                    onClick={() => { setReplacing(image); replacer.current?.click(); }}>
                    <RefreshCw className="size-4" aria-hidden="true" />
                  </IconButton>
                  {product.colourways.length > 1 && (
                    <IconButton label={t('admin.images.transfer', { position: index + 1 })} onClick={() => setTransferring(image)}>
                      <Copy className="size-4" aria-hidden="true" />
                    </IconButton>
                  )}
                  {!(image.primary && protectedPrimary) && (
                    <IconButton label={t('admin.images.delete', { position: index + 1 })} onClick={() => setDeleting(image)}>
                      <Trash2 className="size-4" aria-hidden="true" />
                    </IconButton>
                  )}
                </div>
              </li>
            ))}
          </ol>
          {protectedPrimary && <p className="text-sm text-steel">{t('admin.images.primaryProtected')}</p>}
        </>
      )}

      <Dialog open={zoom !== null} onClose={() => setZoom(null)} title={t('admin.images.zoomTitle')}
        description={zoom?.altText || t('admin.images.altMissingText')}>
        {zoom && <img src={zoom.url} alt={zoom.altText ?? ''} className="max-h-[70vh] w-full rounded-control bg-offwhite object-contain" />}
        {zoom?.width && zoom.height && (
          <p className="mt-2 text-sm text-steel">{t('admin.images.size', { width: zoom.width, height: zoom.height, format: zoom.format ?? '' })}</p>
        )}
      </Dialog>

      <Dialog open={editing !== null} onClose={() => setEditing(null)} title={t('admin.images.editTitle')}>
        {editing && <ImageDetailsForm image={editing} onDone={() => setEditing(null)} />}
      </Dialog>

      <Dialog
        open={deleting !== null}
        onClose={() => setDeleting(null)}
        title={t('admin.images.deleteTitle')}
        description={t('admin.images.deleteBody')}
        footer={
          <div className="flex flex-wrap justify-end gap-3">
            <Button variant="ghost" onClick={() => setDeleting(null)}>{t('common.cancel')}</Button>
            <Button variant="danger" loading={action.isPending} onClick={() => deleting &&
              action.mutate({ kind: 'deleteImage', id: deleting.id, version: deleting.version }, {
                onSuccess: () => { toast.success(t('admin.images.deleted')); setDeleting(null); },
                onError: (error) => toast.error(saveErrorMessage(t, error)),
              })}>
              {t('admin.delete')}
            </Button>
          </div>
        }
      >
        {deleting && <img src={deleting.thumbnailUrl} alt="" className="size-32 rounded-control bg-offwhite object-contain" />}
      </Dialog>

      <Dialog open={transferring !== null} onClose={() => setTransferring(null)} title={t('admin.images.transferTitle')}>
        {transferring && (
          <TransferForm product={product} colour={colour} image={transferring} onDone={() => setTransferring(null)} />
        )}
      </Dialog>
    </div>
  );
}

function ImageDetailsForm({ image, onDone }: { image: AdminImage; onDone: () => void }) {
  const { t } = useTranslation();
  const action = useProductAction();
  const [type, setType] = useState<ImageType>(image.type);
  const [alt, setAlt] = useState(image.altText ?? '');
  const [source, setSource] = useState(image.source ?? '');
  const [licence, setLicence] = useState(image.licence ?? '');
  const [credit, setCredit] = useState(image.credit ?? '');
  const [illustrative, setIllustrative] = useState(image.illustrative);
  const [error, setError] = useState<string | null>(null);

  return (
    <form noValidate className="grid gap-4" onSubmit={(event) => {
      event.preventDefault();
      setError(null);
      action.mutate({
        kind: 'updateImage', id: image.id, imageType: type, altText: alt.trim(), source: source.trim(), licence: licence.trim(),
        credit: credit.trim(), illustrative, version: image.version,
      }, {
        onSuccess: () => { toast.success(t('admin.images.saved')); onDone(); },
        onError: (e) => setError(saveErrorMessage(t, e)),
      });
    }}>
      <FormAlert message={error} />
      <img src={image.thumbnailUrl} alt="" className="size-32 rounded-control bg-offwhite object-contain" />
      <SelectField label={t('admin.images.type')} value={type} onChange={(e) => setType(e.target.value as ImageType)}
        options={IMAGE_TYPES.map((value) => ({ value, label: t(`admin.imageType.${value}`) }))} />
      <TextAreaField label={t('admin.images.alt')} hint={t('admin.images.altHint')} rows={2} maxLength={300} value={alt}
        onChange={(e) => setAlt(e.target.value)} />
      <TextField label={t('admin.images.source')} maxLength={300} value={source} onChange={(e) => setSource(e.target.value)} />
      <div className="grid gap-4 sm:grid-cols-2">
        <TextField label={t('admin.images.licence')} maxLength={300} value={licence} onChange={(e) => setLicence(e.target.value)} />
        <TextField label={t('admin.images.credit')} maxLength={300} value={credit} onChange={(e) => setCredit(e.target.value)} />
      </div>
      <Checkbox label={t('admin.images.illustrative')} checked={illustrative} onChange={(e) => setIllustrative(e.target.checked)} />
      <div className="flex flex-wrap gap-3">
        <Button type="submit" loading={action.isPending}>{t('admin.save')}</Button>
        <Button variant="ghost" onClick={onDone}>{t('common.cancel')}</Button>
      </div>
    </form>
  );
}

function TransferForm({ product, colour, image, onDone }: {
  product: AdminProduct; colour: AdminColourway; image: AdminImage; onDone: () => void;
}) {
  const { t } = useTranslation();
  const action = useProductAction();
  const targets = product.colourways.filter((c) => c.id !== colour.id);
  const [target, setTarget] = useState(String(targets[0]?.id ?? ''));
  const [mode, setMode] = useState<'COPY' | 'MOVE'>('COPY');
  const [error, setError] = useState<string | null>(null);
  const protectedPrimary = image.primary && isLive(product.status) && colour.active;

  return (
    <form noValidate className="grid gap-4" onSubmit={(event) => {
      event.preventDefault();
      setError(null);
      action.mutate({ kind: 'transfer', id: image.id, colourwayId: Number(target), mode }, {
        onSuccess: () => { toast.success(mode === 'COPY' ? t('admin.images.copied') : t('admin.images.movedColour')); onDone(); },
        onError: (e) => setError(saveErrorMessage(t, e)),
      });
    }}>
      <FormAlert message={error} />
      <SelectField label={t('admin.images.targetColour')} value={target} onChange={(e) => setTarget(e.target.value)}
        options={targets.map((c) => ({ value: String(c.id), label: `${c.name} · ${c.styleCode}` }))} />
      <fieldset className="grid gap-2">
        <legend className="mb-1 text-sm font-semibold">{t('admin.images.transferMode')}</legend>
        <label className="flex min-h-11 items-center gap-2 text-sm">
          <input type="radio" name="mode" className="size-4 accent-ink" checked={mode === 'COPY'} onChange={() => setMode('COPY')} />
          {t('admin.images.copy')}
        </label>
        {!protectedPrimary && (
          <label className="flex min-h-11 items-center gap-2 text-sm">
            <input type="radio" name="mode" className="size-4 accent-ink" checked={mode === 'MOVE'} onChange={() => setMode('MOVE')} />
            {t('admin.images.move')}
          </label>
        )}
      </fieldset>
      <div className="flex flex-wrap gap-3">
        <Button type="submit" loading={action.isPending}>{mode === 'COPY' ? t('admin.images.copy') : t('admin.images.move')}</Button>
        <Button variant="ghost" onClick={onDone}>{t('common.cancel')}</Button>
      </div>
    </form>
  );
}
