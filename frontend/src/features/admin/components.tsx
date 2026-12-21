import type { ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import { ChevronLeft, ChevronRight, CircleAlert } from 'lucide-react';
import { Button } from '@/components/ui/Button';
import { ErrorState } from '@/components/ui/States';
import { errorMessage } from '@/features/auth/formErrors';
import { ApiError } from '@/lib/api';
import { usePageTitle } from '@/lib/usePageTitle';

/** Page title at left, actions at right (admin reference composition). Sets the document title too. */
export function AdminPageHeader({ title, description, actions }: { title: string; description?: string; actions?: ReactNode }) {
  usePageTitle(title);
  return (
    <div className="flex flex-wrap items-end justify-between gap-4">
      <div>
        <h1 className="font-display text-3xl font-extrabold tracking-tight">{title}</h1>
        {description && <p className="mt-1 max-w-2xl text-steel">{description}</p>}
      </div>
      {actions && <div className="flex flex-wrap items-center gap-3">{actions}</div>}
    </div>
  );
}

/** A white panel on the off-white admin background. */
export function Panel({ children, className = '' }: { children: ReactNode; className?: string }) {
  return <div className={`rounded-card border border-line bg-paper ${className}`}>{children}</div>;
}

export function FormAlert({ message }: { message: string | null }) {
  if (!message) return null;
  return (
    <p role="alert" className="flex items-start gap-2 rounded-control border border-brick p-3 text-sm font-medium text-brick">
      <CircleAlert className="mt-0.5 size-4 shrink-0" aria-hidden="true" />
      {message}
    </p>
  );
}

export function LoadError({ error, onRetry }: { error: unknown; onRetry: () => void }) {
  const { t } = useTranslation();
  return (
    <ErrorState
      title={t('errors.serverTitle')}
      body={errorMessage(t, error)}
      onRetry={onRetry}
      requestId={error instanceof ApiError ? error.requestId : undefined}
    />
  );
}

/** "Page 2 of 5" with previous and next buttons. Hidden when everything fits on one page. */
export function Pagination({ page, pageSize, total, onPage }: {
  page: number; pageSize: number; total: number; onPage: (page: number) => void;
}) {
  const { t } = useTranslation();
  const pages = Math.max(1, Math.ceil(total / pageSize));
  if (pages <= 1) return null;
  return (
    <nav aria-label={t('admin.pagination.label')} className="flex items-center justify-between gap-4 pt-4">
      <p className="text-sm text-steel" aria-live="polite">{t('admin.pagination.status', { page, pages })}</p>
      <div className="flex gap-2">
        <Button variant="secondary" size="sm" disabled={page <= 1} onClick={() => onPage(page - 1)}
          icon={<ChevronLeft className="size-4" aria-hidden="true" />}>
          {t('admin.pagination.previous')}
        </Button>
        <Button variant="secondary" size="sm" disabled={page >= pages} onClick={() => onPage(page + 1)}>
          {t('admin.pagination.next')}
          <ChevronRight className="size-4" aria-hidden="true" />
        </Button>
      </div>
    </nav>
  );
}

const CARD_TONES = {
  brick: ['bg-brick-soft', 'text-brick'],
  amber: ['bg-curb-soft', 'text-ink'],
  sky: ['bg-offwhite', 'text-charcoal'],
  mint: ['bg-moss-soft', 'text-moss'],
  violet: ['bg-paper', 'text-ink'],
} as const;

/** A summary tile, as in the admin reference: tinted panel, icon, big number, label. */
export function StatCard({ tone, icon, value, label, action, className = '' }: {
  tone: keyof typeof CARD_TONES; icon: ReactNode; value: ReactNode; label: string;
  action?: { label: string; onClick: () => void };
  /** Extra grid classes, e.g. a column span for a long value. */
  className?: string;
}) {
  return (
    <li className={`grid min-w-0 content-start gap-2 rounded-card border border-line p-4 ${CARD_TONES[tone][0]} ${className}`}>
      <span className={`grid size-9 place-items-center rounded-full bg-paper ${CARD_TONES[tone][1]}`}>{icon}</span>
      <p className="font-display text-2xl font-extrabold tabular-nums">{value}</p>
      <p className="text-sm font-medium text-ink">{label}</p>
      {action && (
        <button type="button" onClick={action.onClick}
          className="justify-self-start text-sm font-semibold underline underline-offset-2 hover:no-underline">
          {action.label}
        </button>
      )}
    </li>
  );
}

/**
 * The optional French of an admin-written text (D112). Give its inputs lang="fr"; anything left empty shows the
 * English on French pages.
 */
export function FrenchFields({ children }: { children: ReactNode }) {
  const { t } = useTranslation();
  return (
    <fieldset className="grid gap-4 rounded-control border border-line p-3">
      <legend className="px-1 text-sm font-semibold">{t('admin.french.legend')}</legend>
      <p className="text-sm text-steel">{t('admin.french.hint')}</p>
      {children}
    </fieldset>
  );
}
