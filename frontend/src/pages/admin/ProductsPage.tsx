import { useState } from 'react';
import { Link, useSearchParams } from 'react-router';
import { useTranslation } from 'react-i18next';
import { Download, ImageOff, Package, Plus, Search, Tag, Upload } from 'lucide-react';
import { Badge } from '@/components/ui/Badge';
import { Button } from '@/components/ui/Button';
import { buttonClasses } from '@/components/ui/buttonStyles';
import { SelectField, TextField } from '@/components/ui/Field';
import { EmptyState, Skeleton } from '@/components/ui/States';
import { toast } from '@/components/ui/toast-store';
import { useSession } from '@/features/auth/queries';
import { AdminPageHeader, LoadError, Pagination, Panel } from '@/features/admin/components';
import { formatDateTime, saveErrorMessage } from '@/features/admin/format';
import { hasPermission } from '@/features/admin/nav';
import { BulkPriceDialog } from '@/features/admin/products/BulkPriceDialog';
import { ImportDialog } from '@/features/admin/products/ImportDialog';
import { formatMoney, PRODUCT_STATUSES } from '@/features/admin/products/options';
import { StatusBadge } from '@/features/admin/products/StatusBadge';
import { useAdminProducts, useBrandOptions, type ProductFilters } from '@/features/admin/productQueries';
import type { ProductStatus } from '@/features/admin/types';
import { apiDownload } from '@/lib/api';

export function ProductsPage() {
  const { t } = useTranslation();
  const { data: session } = useSession();
  const canPrice = hasPermission(session?.user, 'pricing.manage');
  const [params, setParams] = useSearchParams();
  const filters: ProductFilters = {
    q: params.get('q') ?? '',
    status: (params.get('status') ?? '') as ProductStatus | '',
    brandId: params.get('brand') ? Number(params.get('brand')) : undefined,
    page: Math.max(1, Number(params.get('page')) || 1),
  };
  const products = useAdminProducts(filters);
  const brands = useBrandOptions();
  const [draft, setDraft] = useState({ q: filters.q, status: filters.status, brand: params.get('brand') ?? '' });
  const [selected, setSelected] = useState<number[]>([]);
  const [pricing, setPricing] = useState(false);
  const [importing, setImporting] = useState(false);
  const [exporting, setExporting] = useState(false);

  const apply = (next: { q: string; status: string; brand: string; page?: number }) => {
    const out: Record<string, string> = {};
    if (next.q.trim()) out.q = next.q.trim();
    if (next.status) out.status = next.status;
    if (next.brand) out.brand = next.brand;
    if (next.page && next.page > 1) out.page = String(next.page);
    setParams(out);
  };

  const exportCsv = async () => {
    setExporting(true);
    try {
      await apiDownload('/admin/products/export.csv', `products-${new Date().toISOString().slice(0, 10)}.csv`, { accept: 'text/csv' });
    } catch (error) {
      toast.error(saveErrorMessage(t, error));
    } finally {
      setExporting(false);
    }
  };

  const rows = products.data?.items ?? [];
  const allOnPage = rows.length > 0 && rows.every((row) => selected.includes(row.id));
  const toggle = (id: number) => setSelected((current) => current.includes(id) ? current.filter((x) => x !== id) : [...current, id]);

  return (
    <div className="grid gap-6 [&>*]:min-w-0">
      <AdminPageHeader
        title={t('admin.products.title')}
        description={t('admin.products.intro')}
        actions={
          <>
            <Button variant="secondary" icon={<Upload className="size-4" aria-hidden="true" />} onClick={() => setImporting(true)}>
              {t('admin.csv.import')}
            </Button>
            <Button variant="secondary" loading={exporting} icon={<Download className="size-4" aria-hidden="true" />}
              onClick={() => void exportCsv()}>
              {t('admin.csv.export')}
            </Button>
            <Link to="/admin/products/new" className={buttonClasses('primary', 'md')}>
              <Plus className="size-4" aria-hidden="true" />
              {t('admin.products.add')}
            </Link>
          </>
        }
      />

      <Panel>
        <form
          role="search"
          className="flex flex-wrap items-end gap-3 border-b border-line p-4"
          onSubmit={(event) => {
            event.preventDefault();
            apply(draft);
          }}
        >
          <div className="min-w-56 flex-1">
            <TextField label={t('admin.products.search')} type="search" value={draft.q}
              onChange={(e) => setDraft({ ...draft, q: e.target.value })} />
          </div>
          <div className="w-44">
            <SelectField label={t('admin.status')} value={draft.status}
              onChange={(e) => setDraft({ ...draft, status: e.target.value as ProductStatus | '' })}
              options={[{ value: '', label: t('admin.products.allStatuses') },
                ...PRODUCT_STATUSES.map((s) => ({ value: s, label: t(`admin.productStatus.${s}`) }))]} />
          </div>
          <div className="w-52">
            <SelectField label={t('admin.products.brand')} value={draft.brand}
              onChange={(e) => setDraft({ ...draft, brand: e.target.value })}
              options={[{ value: '', label: t('admin.products.allBrands') },
                ...(brands.data?.items ?? []).map((b) => ({ value: String(b.id), label: b.name }))]} />
          </div>
          <Button type="submit" variant="secondary" icon={<Search className="size-4" aria-hidden="true" />}>
            {t('admin.search')}
          </Button>
        </form>

        {canPrice && selected.length > 0 && (
          <div className="flex flex-wrap items-center gap-3 border-b border-line bg-curb-soft px-4 py-3" role="region"
            aria-label={t('admin.products.selection')}>
            <p className="text-sm font-semibold" aria-live="polite">{t('admin.products.selected', { count: selected.length })}</p>
            <Button size="sm" icon={<Tag className="size-4" aria-hidden="true" />} onClick={() => setPricing(true)}>
              {t('admin.bulk.open')}
            </Button>
            <Button size="sm" variant="ghost" onClick={() => setSelected([])}>{t('admin.products.clearSelection')}</Button>
          </div>
        )}

        {products.isPending ? (
          <div aria-busy="true" className="grid gap-2 p-4">
            {[0, 1, 2, 3].map((n) => <Skeleton key={n} className="h-16 w-full" />)}
          </div>
        ) : products.isError ? (
          <LoadError error={products.error} onRetry={() => void products.refetch()} />
        ) : rows.length === 0 ? (
          <EmptyState
            icon={<Package className="size-8" aria-hidden="true" />}
            title={filters.q || filters.status || filters.brandId ? t('admin.products.noMatch') : t('admin.products.empty')}
          />
        ) : (
          <div className="overflow-x-auto">
            <table className="w-full min-w-[56rem] text-left">
              <caption className="sr-only">{t('admin.products.title')}</caption>
              <thead className="border-b border-line text-sm text-steel">
                <tr>
                  {canPrice && (
                    <th scope="col" className="w-10 px-4 py-3">
                      <input type="checkbox" className="size-4 accent-ink" checked={allOnPage}
                        aria-label={t('admin.products.selectPage')}
                        onChange={() => setSelected(allOnPage ? selected.filter((id) => !rows.some((r) => r.id === id))
                          : Array.from(new Set([...selected, ...rows.map((r) => r.id)])))} />
                    </th>
                  )}
                  <th scope="col" className="px-4 py-3 font-semibold">{t('admin.products.product')}</th>
                  <th scope="col" className="px-4 py-3 font-semibold">{t('admin.status')}</th>
                  <th scope="col" className="px-4 py-3 font-semibold">{t('admin.products.colours')}</th>
                  <th scope="col" className="px-4 py-3 font-semibold">{t('admin.products.price')}</th>
                  <th scope="col" className="px-4 py-3 font-semibold">{t('admin.products.stock')}</th>
                  <th scope="col" className="px-4 py-3 font-semibold">{t('admin.updated')}</th>
                </tr>
              </thead>
              <tbody>
                {rows.map((row) => (
                  <tr key={row.id} className="border-b border-line last:border-0">
                    {canPrice && (
                      <td className="px-4 py-3">
                        <input type="checkbox" className="size-4 accent-ink" checked={selected.includes(row.id)}
                          aria-label={t('admin.products.selectNamed', { name: row.name })} onChange={() => toggle(row.id)} />
                      </td>
                    )}
                    <td className="px-4 py-3">
                      <div className="flex items-center gap-3">
                        <div className="grid size-14 shrink-0 place-items-center overflow-hidden rounded-control bg-offwhite">
                          {row.thumbnailUrl ? (
                            <img src={row.thumbnailUrl} alt="" width={56} height={56} loading="lazy" className="size-full object-contain" />
                          ) : (
                            <ImageOff className="size-5 text-steel" aria-hidden="true" />
                          )}
                        </div>
                        <div className="min-w-0">
                          <Link to={`/admin/products/${row.id}`} className="font-semibold hover:underline">{row.name}</Link>
                          <p className="text-sm text-steel">{row.brandName}</p>
                        </div>
                      </div>
                    </td>
                    <td className="px-4 py-3">
                      <div className="flex flex-wrap gap-2">
                        <StatusBadge status={row.status} />
                        {row.imageIssues > 0 && (
                          <Badge tone="sale">{t('admin.products.imageIssues', { count: row.imageIssues })}</Badge>
                        )}
                      </div>
                    </td>
                    <td className="px-4 py-3 text-sm">
                      {t('admin.products.colourSizes', { colours: row.colourCount, sizes: row.sizeCount })}
                    </td>
                    <td className="px-4 py-3 text-sm">
                      {row.minPrice === undefined ? '—'
                        : row.minPrice === row.maxPrice ? formatMoney(row.minPrice)
                          : `${formatMoney(row.minPrice)} – ${formatMoney(row.maxPrice ?? row.minPrice)}`}
                    </td>
                    <td className="px-4 py-3 text-sm">{t('admin.products.onHand', { count: row.onHand })}</td>
                    <td className="px-4 py-3 text-sm text-steel">{formatDateTime(row.updatedAt)}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </Panel>
      {products.data && (
        <Pagination page={products.data.page} pageSize={products.data.pageSize} total={products.data.total}
          onPage={(page) => apply({ ...draft, status: filters.status, page })} />
      )}

      <BulkPriceDialog open={pricing} productIds={selected} onClose={() => setPricing(false)}
        onApplied={() => { setPricing(false); setSelected([]); }} />
      <ImportDialog open={importing} onClose={() => setImporting(false)} />
    </div>
  );
}
