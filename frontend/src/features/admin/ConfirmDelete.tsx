import { useTranslation } from 'react-i18next';
import { Button } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';

/** Asks before something is deleted for good. */
export function ConfirmDelete({ open, body, pending, onConfirm, onClose }: {
  open: boolean; body: string; pending: boolean; onConfirm: () => void; onClose: () => void;
}) {
  const { t } = useTranslation();
  return (
    <Dialog open={open} onClose={onClose} title={t('admin.help.deleteTitle')} description={body}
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
