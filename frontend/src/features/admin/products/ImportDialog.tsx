import { useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { FileUp } from 'lucide-react';
import { Button } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { toast } from '@/components/ui/toast-store';
import { FormAlert } from '../components';
import { saveErrorMessage } from '../format';
import { useProductImport } from '../productQueries';
import type { ImportResult } from '../types';

/** CSV import: choose a file, read the preview and its row errors, then apply (nothing is saved while errors exist). */
export function ImportDialog({ open, onClose }: { open: boolean; onClose: () => void }) {
  const { t } = useTranslation();
  const upload = useProductImport();
  const input = useRef<HTMLInputElement>(null);
  const [file, setFile] = useState<File | null>(null);
  const [result, setResult] = useState<ImportResult | null>(null);
  const [error, setError] = useState<string | null>(null);

  const close = () => {
    setFile(null);
    setResult(null);
    setError(null);
    onClose();
  };

  const send = async (chosen: File, apply: boolean) => {
    setError(null);
    try {
      const next = await upload.mutateAsync({ file: chosen, apply });
      if (next.applied) {
        toast.success(t('admin.csv.applied', { count: next.rows }));
        close();
      } else {
        setResult(next);
      }
    } catch (e) {
      setError(saveErrorMessage(t, e));
    }
  };

  const counts = result?.counts;
  const ok = result !== null && result.errors.length === 0;

  return (
    <Dialog
      open={open}
      onClose={close}
      title={t('admin.csv.importTitle')}
      description={t('admin.csv.importIntro')}
      footer={
        <div className="flex flex-wrap justify-end gap-3">
          <Button variant="ghost" onClick={close}>{t('common.cancel')}</Button>
          {ok && file && (
            <Button loading={upload.isPending} onClick={() => void send(file, true)}>{t('admin.csv.apply', { count: result.rows })}</Button>
          )}
        </div>
      }
    >
      <div className="grid gap-4">
        <FormAlert message={error} />
        <input ref={input} type="file" accept=".csv,text/csv" className="sr-only" tabIndex={-1} aria-hidden="true"
          onChange={(e) => {
            const chosen = e.target.files?.[0];
            e.target.value = '';
            if (!chosen) return;
            setFile(chosen);
            setResult(null);
            void send(chosen, false);
          }} />
        <div className="flex flex-wrap items-center gap-3">
          <Button variant="secondary" loading={upload.isPending && !result} icon={<FileUp className="size-4" aria-hidden="true" />}
            onClick={() => input.current?.click()}>
            {file ? t('admin.csv.chooseAnother') : t('admin.csv.choose')}
          </Button>
          {file && <p className="text-sm text-steel">{file.name}</p>}
        </div>
        <p className="text-sm text-steel">{t('admin.csv.rules')}</p>

        {result && counts && (
          <div className="grid gap-3" aria-live="polite">
            {ok ? (
              <p className="rounded-control bg-moss-soft p-3 text-sm" role="status">
                {t('admin.csv.summary', {
                  rows: result.rows,
                  products: counts.productsCreated, productsUpdated: counts.productsUpdated,
                  colours: counts.coloursCreated, coloursUpdated: counts.coloursUpdated,
                  sizes: counts.sizesCreated, sizesUpdated: counts.sizesUpdated,
                })}
              </p>
            ) : (
              <>
                <p className="text-sm font-semibold text-brick">
                  {t('admin.csv.errors', { count: result.errors.length })}
                  {result.errorsTruncated && ` ${t('admin.csv.truncated')}`}
                </p>
                <div className="max-h-72 overflow-auto rounded-control border border-line">
                  <table className="w-full text-left text-sm">
                    <caption className="sr-only">{t('admin.csv.errorCaption')}</caption>
                    <thead className="sticky top-0 bg-offwhite">
                      <tr>
                        <th scope="col" className="px-3 py-2 font-semibold">{t('admin.csv.line')}</th>
                        <th scope="col" className="px-3 py-2 font-semibold">{t('admin.csv.column')}</th>
                        <th scope="col" className="px-3 py-2 font-semibold">{t('admin.csv.problem')}</th>
                      </tr>
                    </thead>
                    <tbody>
                      {result.errors.map((row, index) => (
                        <tr key={index} className="border-t border-line">
                          <td className="px-3 py-2">{row.line}</td>
                          <td className="px-3 py-2 font-mono text-xs">{row.column ?? '—'}</td>
                          <td className="px-3 py-2">{row.message}</td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
              </>
            )}
          </div>
        )}
      </div>
    </Dialog>
  );
}
