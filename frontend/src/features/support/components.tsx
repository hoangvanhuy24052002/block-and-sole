import { useEffect, useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useQuery } from '@tanstack/react-query';
import { ImagePlus, X } from 'lucide-react';
import { Badge, type BadgeTone } from '@/components/ui/Badge';
import { Button } from '@/components/ui/Button';
import { TextAreaField } from '@/components/ui/Field';
import { Skeleton } from '@/components/ui/States';
import { cn } from '@/lib/cn';
import { fetchAttachment } from './queries';
import type { Attachment, Message, TicketStatus } from './types';
import { intlLocale } from '@/lib/locale';

const STATUS_TONE: Record<TicketStatus, BadgeTone> = {
  OPEN: 'accent',
  WAITING_ON_US: 'accent',
  WAITING_ON_CUSTOMER: 'dark',
  RESOLVED: 'success',
  CLOSED: 'neutral',
};

/** Status as the customer reads it ("waiting on us" is "we're on it"). */
export function TicketStatusBadge({ status, staff = false }: { status: TicketStatus; staff?: boolean }) {
  const { t } = useTranslation();
  return <Badge tone={STATUS_TONE[status]}>{t(staff ? `support.staffStatus.${status}` : `support.status.${status}`)}</Badge>;
}

/** A private attachment: fetched with the session (or guest token) and shown from a temporary object URL. */
export function PrivateImage({ path, token, alt, className }: { path: string; token?: string; alt: string; className?: string }) {
  const { t } = useTranslation();
  const image = useQuery({
    queryKey: ['attachment', path, token ?? null],
    queryFn: async () => URL.createObjectURL(await fetchAttachment(path, token)),
    staleTime: Infinity,
    gcTime: 0,
    retry: false,
  });
  useEffect(() => {
    const url = image.data;
    return () => {
      if (url) URL.revokeObjectURL(url);
    };
  }, [image.data]);
  if (image.isPending) return <Skeleton className={cn('size-28', className)} />;
  if (image.isError) {
    return <p className={cn('grid size-28 place-items-center bg-offwhite p-2 text-center text-xs text-steel', className)}>{t('support.imageError')}</p>;
  }
  return (
    <a href={image.data} target="_blank" rel="noreferrer" className={cn('block rounded-control', className)}>
      <img src={image.data} alt={alt} className="size-28 rounded-control object-cover" />
    </a>
  );
}

/**
 * The conversation, oldest first. {@code attachmentPath} gives the API path of an attachment; internal notes
 * (staff only) are drawn on a yellow card.
 */
export function TicketThread({ messages, attachmentPath, token, customerName, formatTime }: {
  messages: (Message & { internal?: boolean })[];
  attachmentPath: (a: Attachment) => string;
  token?: string;
  customerName?: string;
  /** How message times read; the admin passes its store-time-zone formatter. Default: the visitor's own zone. */
  formatTime?: (iso: string) => string;
}) {
  const { t } = useTranslation();
  return (
    <ol className="flex flex-col gap-4" aria-label={t('support.conversation')}>
      {messages.map((m) => (
        <li key={m.id}
          className={cn('flex flex-col gap-2 rounded-card border p-4',
            m.internal ? 'border-curb bg-curb/15' : m.fromStaff ? 'border-line bg-offwhite' : 'border-line bg-paper')}>
          <p className="flex flex-wrap items-center gap-2 text-sm">
            <span className="font-semibold">
              {m.fromStaff ? t('support.fromStaff', { name: m.author }) : customerName ?? m.author}
            </span>
            {m.internal && <Badge tone="accent">{t('support.internalNote')}</Badge>}
            <time dateTime={m.createdAt} className="text-steel">
              {formatTime ? formatTime(m.createdAt) : new Date(m.createdAt).toLocaleString(intlLocale(), { dateStyle: 'medium', timeStyle: 'short' })}
            </time>
          </p>
          <div className="flex flex-col gap-2 whitespace-pre-line break-words text-sm">{m.message}</div>
          {m.attachments.length > 0 && (
            <ul className="flex flex-wrap gap-2" aria-label={t('support.attachments')}>
              {m.attachments.map((a, i) => (
                <li key={a.id}>
                  <PrivateImage path={attachmentPath(a)} token={token} alt={t('support.attachmentAlt', { n: i + 1 })} />
                </li>
              ))}
            </ul>
          )}
        </li>
      ))}
    </ol>
  );
}

const ACCEPT = ['image/jpeg', 'image/png', 'image/webp'];

/** Up to {@code max} images; checks type and size before upload (the server checks the contents again). */
export function AttachmentPicker({ files, onChange, max, maxMb }: {
  files: File[];
  onChange: (files: File[]) => void;
  max: number;
  maxMb: number;
}) {
  const { t } = useTranslation();
  const input = useRef<HTMLInputElement>(null);
  const hintId = useId();
  const [error, setError] = useState<string | null>(null);
  const add = (list: FileList | null) => {
    if (!list) return;
    const next = [...files];
    for (const f of Array.from(list)) {
      if (!ACCEPT.includes(f.type)) {
        setError(t('support.fileType'));
        return;
      }
      if (f.size > maxMb * 1024 * 1024) {
        setError(t('support.fileSize', { mb: maxMb }));
        return;
      }
      next.push(f);
    }
    if (next.length > max) {
      setError(t('support.fileCount', { count: max }));
      return;
    }
    setError(null);
    onChange(next);
  };
  return (
    <div className="flex flex-col gap-2">
      <div className="flex flex-wrap items-center gap-3">
        <Button type="button" variant="secondary" size="sm" disabled={files.length >= max}
          aria-describedby={hintId} onClick={() => input.current?.click()}>
          <ImagePlus className="size-4" aria-hidden="true" />
          {t('support.addImages')}
        </Button>
        <p id={hintId} className="text-xs text-steel">{t('support.fileHint', { count: max, mb: maxMb })}</p>
        <input ref={input} type="file" accept={ACCEPT.join(',')} multiple className="sr-only" tabIndex={-1}
          aria-label={t('support.addImages')}
          onChange={(e) => {
            add(e.target.files);
            e.target.value = '';
          }} />
      </div>
      {error && <p role="alert" className="text-sm font-medium text-brick">{error}</p>}
      {files.length > 0 && (
        <ul className="flex flex-wrap gap-2">
          {files.map((f, i) => (
            <li key={`${f.name}-${i}`} className="flex items-center gap-2 rounded-control border border-line px-2 py-1 text-xs">
              <span className="max-w-40 truncate">{f.name}</span>
              <button type="button" className="rounded-control p-0.5" aria-label={t('support.removeFile', { name: f.name })}
                onClick={() => onChange(files.filter((_, j) => j !== i))}>
                <X className="size-3.5" aria-hidden="true" />
              </button>
            </li>
          ))}
        </ul>
      )}
    </div>
  );
}

/** Reply box under a ticket. Clears itself after a successful send. */
export function ReplyBox({ onSend, pending, max, maxMb, label, submitLabel, error }: {
  onSend: (message: string, files: File[], done: () => void) => void;
  pending: boolean;
  max: number;
  maxMb: number;
  label?: string;
  submitLabel?: string;
  error?: string | null;
}) {
  const { t } = useTranslation();
  const [message, setMessage] = useState('');
  const [files, setFiles] = useState<File[]>([]);
  const [invalid, setInvalid] = useState<string | null>(null);
  return (
    <form className="flex flex-col gap-3" noValidate
      onSubmit={(e) => {
        e.preventDefault();
        const text = message.trim();
        if (!text) {
          setInvalid(t('support.messageRequired'));
          return;
        }
        if (/[<>]/.test(text)) {
          setInvalid(t('support.plainText'));
          return;
        }
        setInvalid(null);
        onSend(text, files, () => {
          setMessage('');
          setFiles([]);
        });
      }}>
      <TextAreaField label={label ?? t('support.replyLabel')} rows={5} maxLength={5000} value={message}
        error={invalid ?? error ?? undefined} onChange={(e) => setMessage(e.target.value)} />
      <AttachmentPicker files={files} onChange={setFiles} max={max} maxMb={maxMb} />
      <div>
        <Button type="submit" loading={pending}>{submitLabel ?? t('support.send')}</Button>
      </div>
    </form>
  );
}
