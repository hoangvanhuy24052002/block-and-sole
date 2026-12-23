import { useEffect, useId, useRef, type ReactNode } from 'react';
import { X } from 'lucide-react';
import { useTranslation } from 'react-i18next';
import { cn } from '@/lib/cn';
import { IconButton } from './Button';

interface DialogProps {
  open: boolean;
  onClose: () => void;
  title: string;
  description?: string;
  children: ReactNode;
  footer?: ReactNode;
  /** `drawer` slides in from the right (bag, filters); `modal` is centred. */
  variant?: 'modal' | 'drawer';
}

/**
 * Built on the native <dialog> element opened with showModal(): the browser makes the rest of
 * the page inert (focus is trapped), closes on Escape, and returns focus to the trigger.
 */
export function Dialog({ open, onClose, title, description, children, footer, variant = 'modal' }: DialogProps) {
  const { t } = useTranslation();
  const ref = useRef<HTMLDialogElement>(null);
  const opener = useRef<Element | null>(null);
  const titleId = useId();
  const descriptionId = useId();

  useEffect(() => {
    const dialog = ref.current;
    if (!dialog) return;
    if (open && !dialog.open) {
      opener.current = document.activeElement;
      dialog.showModal();
    }
    if (!open && dialog.open) dialog.close();
  }, [open]);

  // The browser gives focus back when a dialog closes, but not when an open one is taken off the page.
  useEffect(() => () => {
    const button = opener.current;
    if (document.activeElement === document.body && button instanceof HTMLElement && button.isConnected) button.focus();
  }, []);

  return (
    <dialog
      ref={ref}
      aria-labelledby={titleId}
      aria-describedby={description ? descriptionId : undefined}
      onCancel={(event) => {
        event.preventDefault();
        onClose();
      }}
      onClick={(event) => {
        // A click on the backdrop lands on the <dialog> element itself.
        if (event.target === ref.current) onClose();
      }}
      className={cn(
        'bg-paper text-ink backdrop:bg-ink/55 open:animate-fade-in',
        variant === 'modal'
          ? 'm-auto w-[min(32rem,calc(100vw-2rem))] rounded-card p-0'
          : 'my-0 mr-0 ml-auto h-dvh max-h-none w-[min(26rem,100vw)] max-w-none p-0',
      )}
    >
      <div className={cn('flex flex-col', variant === 'drawer' && 'h-full')}>
        <header className="flex items-start justify-between gap-4 border-b border-line px-6 py-4">
          <div>
            <h2 id={titleId} className="text-xl">
              {title}
            </h2>
            {description && (
              <p id={descriptionId} className="mt-1 text-sm text-steel">
                {description}
              </p>
            )}
          </div>
          <IconButton label={t('a11y.close')} onClick={onClose} className="-mr-3 -mt-1">
            <X className="size-5" aria-hidden="true" />
          </IconButton>
        </header>
        <div className={cn('px-6 py-5', variant === 'drawer' && 'flex-1 overflow-y-auto')}>{children}</div>
        {footer && <footer className="flex justify-end gap-3 border-t border-line px-6 py-4">{footer}</footer>}
      </div>
    </dialog>
  );
}
