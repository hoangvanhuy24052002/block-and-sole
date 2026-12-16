import { Fragment, useState } from 'react';
import { useSearchParams } from 'react-router';
import { useTranslation } from 'react-i18next';
import { ChevronDown, ChevronRight, ScrollText } from 'lucide-react';
import { Button } from '@/components/ui/Button';
import { SelectField, TextField } from '@/components/ui/Field';
import { EmptyState, Skeleton } from '@/components/ui/States';
import { AdminPageHeader, LoadError, Pagination, Panel } from '@/features/admin/components';
import { changedFields, formatDateTime } from '@/features/admin/format';
import { useAuditEntityTypes, useAuditLog } from '@/features/admin/queries';
import type { AuditEntry } from '@/features/admin/types';

/** Read-only audit log (spec section 14): who, what, when, before and after. Nobody can edit it. */
export function AuditLogPage() {
  const { t } = useTranslation();
  const [params, setParams] = useSearchParams();
  const filters = {
    entityType: params.get('entityType') ?? '',
    from: params.get('from') ?? '',
    to: params.get('to') ?? '',
    page: Math.max(1, Number(params.get('page')) || 1),
  };
  const log = useAuditLog(filters);
  const types = useAuditEntityTypes();
  const [draft, setDraft] = useState({ entityType: filters.entityType, from: filters.from, to: filters.to });
  const [open, setOpen] = useState<number | null>(null);
  const entityLabel = useEntityLabel();

  const apply = (next: typeof draft & { page?: number }) => {
    const out: Record<string, string> = {};
    if (next.entityType) out.entityType = next.entityType;
    if (next.from) out.from = next.from;
    if (next.to) out.to = next.to;
    if (next.page && next.page > 1) out.page = String(next.page);
    setParams(out);
  };

  return (
    <div className="grid gap-6 [&>*]:min-w-0">
      <AdminPageHeader title={t('admin.audit.title')} description={t('admin.audit.intro')} />
      <Panel>
        <form
          className="flex flex-wrap items-end gap-3 border-b border-line p-4"
          onSubmit={(event) => {
            event.preventDefault();
            apply(draft);
          }}
        >
          <div className="w-48">
            <SelectField
              label={t('admin.audit.entityType')}
              value={draft.entityType}
              onChange={(e) => setDraft({ ...draft, entityType: e.target.value })}
              options={[
                { value: '', label: t('admin.audit.allTypes') },
                ...(types.data ?? []).map((type) => ({ value: type, label: entityLabel(type) })),
              ]}
            />
          </div>
          <div className="w-44">
            <TextField label={t('admin.audit.from')} type="date" value={draft.from}
              onChange={(e) => setDraft({ ...draft, from: e.target.value })} />
          </div>
          <div className="w-44">
            <TextField label={t('admin.audit.to')} type="date" value={draft.to}
              onChange={(e) => setDraft({ ...draft, to: e.target.value })} />
          </div>
          <Button type="submit" variant="secondary">{t('admin.audit.apply')}</Button>
          {(filters.entityType || filters.from || filters.to) && (
            <Button variant="ghost" onClick={() => {
              setDraft({ entityType: '', from: '', to: '' });
              setParams({});
            }}>
              {t('admin.audit.clear')}
            </Button>
          )}
        </form>

        {log.isPending ? (
          <div aria-busy="true" className="grid gap-2 p-4">
            {[0, 1, 2, 3].map((n) => <Skeleton key={n} className="h-12 w-full" />)}
          </div>
        ) : log.isError ? (
          <LoadError error={log.error} onRetry={() => void log.refetch()} />
        ) : log.data.items.length === 0 ? (
          <EmptyState icon={<ScrollText className="size-8" aria-hidden="true" />} title={t('admin.audit.empty')} />
        ) : (
          <div className="overflow-x-auto">
            <table className="w-full min-w-[44rem] text-left">
              <caption className="sr-only">{t('admin.audit.title')}</caption>
              <thead className="border-b border-line text-sm text-steel">
                <tr>
                  <th scope="col" className="px-4 py-3 font-semibold">{t('admin.audit.when')}</th>
                  <th scope="col" className="px-4 py-3 font-semibold">{t('admin.audit.who')}</th>
                  <th scope="col" className="px-4 py-3 font-semibold">{t('admin.audit.what')}</th>
                  <th scope="col" className="px-4 py-3 text-right font-semibold">{t('admin.audit.changes')}</th>
                </tr>
              </thead>
              <tbody>
                {log.data.items.map((entry) => (
                  <Fragment key={entry.id}>
                    <tr className="border-b border-line">
                      <td className="px-4 py-3 text-sm whitespace-nowrap">{formatDateTime(entry.occurredAt)}</td>
                      <td className="px-4 py-3 text-sm">{entry.actorName}</td>
                      <td className="px-4 py-3">
                        <p className="font-medium">{entry.summary}</p>
                        <p className="text-sm text-steel">{entityLabel(entry.entityType)} · {entry.action}</p>
                      </td>
                      <td className="px-4 py-3 text-right">
                        <Button
                          variant="ghost"
                          size="sm"
                          aria-expanded={open === entry.id}
                          aria-controls={`audit-${entry.id}`}
                          onClick={() => setOpen(open === entry.id ? null : entry.id)}
                          icon={open === entry.id
                            ? <ChevronDown className="size-4" aria-hidden="true" />
                            : <ChevronRight className="size-4" aria-hidden="true" />}
                        >
                          {open === entry.id ? t('admin.audit.hideChanges') : t('admin.audit.showChanges')}
                        </Button>
                      </td>
                    </tr>
                    {open === entry.id && (
                      <tr id={`audit-${entry.id}`} className="border-b border-line bg-offwhite/60">
                        <td colSpan={4} className="px-4 py-4">
                          <ChangeTable entry={entry} />
                        </td>
                      </tr>
                    )}
                  </Fragment>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </Panel>
      {log.data && (
        <Pagination page={log.data.page} pageSize={log.data.pageSize} total={log.data.total}
          onPage={(page) => apply({ ...filters, page })} />
      )}
    </div>
  );
}

/** Known record types get their translated name; a type added later shows its code until it has one. */
function useEntityLabel() {
  const { t } = useTranslation();
  const names: Record<string, string> = {
    brand: t('admin.audit.entities.brand'),
    category: t('admin.audit.entities.category'),
    review: t('admin.audit.entities.review'),
    product: t('admin.audit.entities.product'),
    colourway: t('admin.audit.entities.colourway'),
    variant: t('admin.audit.entities.variant'),
    image: t('admin.audit.entities.image'),
    'product-import': t('admin.audit.entities.product-import'),
    location: t('admin.audit.entities.location'),
    transfer: t('admin.audit.entities.transfer'),
    supplier: t('admin.audit.entities.supplier'),
    'purchase-order': t('admin.audit.entities.purchase-order'),
    order: t('admin.audit.entities.order'),
    customer: t('admin.audit.entities.customer'),
    staff: t('admin.audit.entities.staff'),
  };
  return (type: string) => names[type] ?? type;
}

/** Fields that changed, side by side. Creations show only "after", deletions only "before". */
function ChangeTable({ entry }: { entry: AuditEntry }) {
  const { t } = useTranslation();
  const rows = changedFields(entry.before, entry.after);
  const show = (value: unknown) => value === undefined ? '—' : value === null ? t('admin.audit.emptyValue')
    : typeof value === 'string' ? value : JSON.stringify(value);
  if (rows.length === 0) return <p className="text-sm text-steel">{t('admin.audit.noFieldChanges')}</p>;
  return (
    <table className="w-full text-left text-sm">
      <caption className="sr-only">{t('admin.audit.changesFor', { summary: entry.summary })}</caption>
      <thead className="text-steel">
        <tr>
          <th scope="col" className="py-1 pr-4 font-semibold">{t('admin.audit.field')}</th>
          <th scope="col" className="py-1 pr-4 font-semibold">{t('admin.audit.before')}</th>
          <th scope="col" className="py-1 font-semibold">{t('admin.audit.after')}</th>
        </tr>
      </thead>
      <tbody>
        {rows.map((row) => (
          <tr key={row.field} className="align-top">
            <th scope="row" className="py-1 pr-4 font-mono font-normal">{row.field}</th>
            <td className="py-1 pr-4 break-all">{show(row.before)}</td>
            <td className="py-1 break-all">{show(row.after)}</td>
          </tr>
        ))}
      </tbody>
    </table>
  );
}
