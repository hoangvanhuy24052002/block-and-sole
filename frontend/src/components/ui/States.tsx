import type { ReactNode } from 'react';
import { RotateCw } from 'lucide-react';
import { useTranslation } from 'react-i18next';
import { cn } from '@/lib/cn';
import { Button } from './Button';

/** Grey placeholder shown while content loads. The loading region itself sets aria-busy. */
export function Skeleton({ className }: { className?: string }) {
  return <div aria-hidden="true" className={cn('animate-pulse-soft rounded-control bg-offwhite', className)} />;
}

interface StateProps {
  icon?: ReactNode;
  title: string;
  body?: string;
  action?: ReactNode;
  className?: string;
}

/** Nothing to show yet: an empty bag, no search results, no orders. */
export function EmptyState({ icon, title, body, action, className }: StateProps) {
  return (
    <div className={cn('flex flex-col items-center gap-3 px-6 py-14 text-center', className)}>
      {icon && <div className="mb-1 text-steel">{icon}</div>}
      <h2 className="text-xl">{title}</h2>
      {body && <p className="max-w-md text-steel">{body}</p>}
      {action && <div className="mt-3">{action}</div>}
    </div>
  );
}

interface ErrorStateProps extends Omit<StateProps, 'action'> {
  onRetry?: () => void;
  requestId?: string | undefined;
}

/** Something failed. Offers a retry and shows the request ID so support can find the log. */
export function ErrorState({ icon, title, body, onRetry, requestId, className }: ErrorStateProps) {
  const { t } = useTranslation();
  return (
    <div role="alert" className={cn('flex flex-col items-center gap-3 px-6 py-14 text-center', className)}>
      {icon && <div className="mb-1 text-brick">{icon}</div>}
      <h2 className="text-xl">{title}</h2>
      {body && <p className="max-w-md text-steel">{body}</p>}
      {onRetry && (
        <Button variant="secondary" onClick={onRetry} icon={<RotateCw className="size-4" aria-hidden="true" />} className="mt-3">
          {t('errors.tryAgain')}
        </Button>
      )}
      {requestId && <p className="text-xs text-steel">{t('errors.reference', { id: requestId })}</p>}
    </div>
  );
}
