import { useState } from 'react';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router';
import { useTranslation } from 'react-i18next';
import { ArrowLeft, Ban, KeyRound, MailPlus, RotateCcw, Search, Send, UserPlus, UsersRound } from 'lucide-react';
import { Badge, type BadgeTone } from '@/components/ui/Badge';
import { Button } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { Checkbox, SelectField, TextAreaField, TextField } from '@/components/ui/Field';
import { EmptyState, Skeleton } from '@/components/ui/States';
import { toast } from '@/components/ui/toast-store';
import { AdminPageHeader, FormAlert, LoadError, Pagination, Panel } from '@/features/admin/components';
import { formatDateTime } from '@/features/admin/format';
import { useLocations } from '@/features/admin/inventory/queries';
import { orderErrorMessage } from '@/features/admin/orders/options';
import { useStaff, useStaffAction, useStaffActivity, useStaffMember, useStaffRoles } from '@/features/admin/people/queries';
import type { RoleView, StaffRow, StaffStatus } from '@/features/admin/people/types';
import { ApiError } from '@/lib/api';

const STATUSES: readonly StaffStatus[] = ['INVITED', 'ACTIVE', 'DISABLED'];
const TONES: Record<StaffStatus, BadgeTone> = { INVITED: 'accent', ACTIVE: 'success', DISABLED: 'dark' };
const EMAIL = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;

export function StaffPage() {
  const { t } = useTranslation();
  const [params, setParams] = useSearchParams();
  const filters = { q: params.get('q') ?? '', status: params.get('status') ?? '', page: Math.max(1, Number(params.get('page')) || 1) };
  const [draft, setDraft] = useState(filters);
  const [inviting, setInviting] = useState(false);
  const staff = useStaff(filters);
  const roles = useStaffRoles();
  const roleName = (code: string) => roles.data?.find((r) => r.code === code)?.name ?? code;
  const apply = (next: Partial<typeof filters>) => {
    const merged = { ...filters, ...next, page: next.page ?? 1 };
    const out: Record<string, string> = {};
    if (merged.q) out.q = merged.q;
    if (merged.status) out.status = merged.status;
    if (merged.page > 1) out.page = String(merged.page);
    setParams(out);
  };

  return (
    <div className="grid gap-6 [&>*]:min-w-0">
      <AdminPageHeader title={t('admin.staff.title')} description={t('admin.staff.intro')}
        actions={
          <Button icon={<UserPlus className="size-4" aria-hidden="true" />} onClick={() => setInviting(true)}>{t('admin.staff.invite')}</Button>
        } />
      <Panel>
        <form role="search" className="flex flex-wrap items-end gap-3 border-b border-line p-4"
          onSubmit={(event) => {
            event.preventDefault();
            apply({ q: draft.q.trim(), status: draft.status });
          }}>
          <div className="min-w-56 flex-1">
            <TextField label={t('admin.staff.search')} type="search" value={draft.q} onChange={(e) => setDraft({ ...draft, q: e.target.value })} />
          </div>
          <div className="w-48">
            <SelectField label={t('admin.status')} value={draft.status} onChange={(e) => setDraft({ ...draft, status: e.target.value })}
              options={[{ value: '', label: t('admin.staff.allStatuses') },
                ...STATUSES.map((s) => ({ value: s, label: t(`admin.staffStatus.${s}`) }))]} />
          </div>
          <Button type="submit" variant="secondary" icon={<Search className="size-4" aria-hidden="true" />}>{t('admin.search')}</Button>
        </form>
        {staff.isPending ? (
          <div aria-busy="true" className="grid gap-2 p-4">
            {[0, 1, 2].map((n) => <Skeleton key={n} className="h-14 w-full" />)}
          </div>
        ) : staff.isError ? (
          <LoadError error={staff.error} onRetry={() => void staff.refetch()} />
        ) : staff.data.items.length === 0 ? (
          <EmptyState icon={<UsersRound className="size-8" aria-hidden="true" />}
            title={filters.q || filters.status ? t('admin.staff.noMatch') : t('admin.staff.empty')} />
        ) : (
          <div className="overflow-x-auto">
            <table className="w-full min-w-[56rem] text-left text-sm">
              <caption className="sr-only">{t('admin.staff.title')}</caption>
              <thead className="border-b border-line text-steel">
                <tr>
                  <th scope="col" className="px-4 py-3 font-semibold">{t('admin.customers.name')}</th>
                  <th scope="col" className="px-3 py-3 font-semibold">{t('admin.staff.roles')}</th>
                  <th scope="col" className="px-3 py-3 font-semibold">{t('admin.staff.store')}</th>
                  <th scope="col" className="px-3 py-3 font-semibold">{t('admin.status')}</th>
                  <th scope="col" className="px-4 py-3 font-semibold">{t('admin.staff.lastSignIn')}</th>
                </tr>
              </thead>
              <tbody>
                {staff.data.items.map((row) => (
                  <tr key={row.id} className="border-b border-line last:border-0">
                    <td className="px-4 py-3">
                      <Link to={`/admin/staff/${row.id}`} className="font-semibold hover:underline">{row.firstName} {row.lastName}</Link>
                      {row.self && <span className="ml-2 text-steel">({t('admin.staff.you')})</span>}
                      <p className="text-steel">{row.email}</p>
                    </td>
                    <td className="px-3 py-3">{row.roles.map(roleName).join(', ')}</td>
                    <td className="px-3 py-3">{row.store?.name ?? '—'}</td>
                    <td className="px-3 py-3"><Badge tone={TONES[row.status]}>{t(`admin.staffStatus.${row.status}`)}</Badge></td>
                    <td className="px-4 py-3 text-steel">{row.lastLoginAt ? formatDateTime(row.lastLoginAt) : t('admin.customers.never')}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </Panel>
      {staff.data && (
        <Pagination page={staff.data.page} pageSize={staff.data.pageSize} total={staff.data.total} onPage={(p) => apply({ page: p })} />
      )}
      {inviting && <InviteDialog onClose={() => setInviting(false)} />}
    </div>
  );
}

/** Role tick boxes; the store picker appears once Store staff is ticked, since that role works at one store. */
function AccessFields({ roles, picked, onPick, storeId, onStore, errors }: {
  roles: RoleView[]; picked: string[]; onPick: (codes: string[]) => void; storeId: string; onStore: (id: string) => void;
  errors: { roles?: string; storeId?: string };
}) {
  const { t } = useTranslation();
  const locations = useLocations();
  const stores = (locations.data ?? []).filter((l) => l.type === 'STORE' && l.active);
  return (
    <>
      <fieldset className="grid gap-2" aria-describedby={errors.roles ? 'roles-error' : undefined}>
        <legend className="mb-1 font-semibold">{t('admin.staff.roles')}</legend>
        {roles.map((role) => (
          <div key={role.code}>
            <Checkbox label={role.name} checked={picked.includes(role.code)} disabled={!role.grantable && !picked.includes(role.code)}
              aria-describedby={`role-${role.code}`}
              onChange={(e) => onPick(e.target.checked ? [...picked, role.code] : picked.filter((c) => c !== role.code))} />
            <p id={`role-${role.code}`} className="ml-7.5 text-sm text-steel">{role.description}</p>
          </div>
        ))}
        {errors.roles && <p id="roles-error" className="text-sm font-medium text-brick">{errors.roles}</p>}
      </fieldset>
      {picked.includes('STAFF') && (
        <SelectField label={t('admin.staff.store')} required value={storeId} error={errors.storeId}
          hint={t('admin.staff.storeHint')} onChange={(e) => onStore(e.target.value)}
          options={[{ value: '', label: t('admin.choose') }, ...stores.map((s) => ({ value: String(s.id), label: s.name }))]} />
      )}
    </>
  );
}

function InviteDialog({ onClose }: { onClose: () => void }) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const roles = useStaffRoles();
  const action = useStaffAction();
  const [values, setValues] = useState({ firstName: '', lastName: '', email: '' });
  const [picked, setPicked] = useState<string[]>([]);
  const [storeId, setStoreId] = useState('');
  const [errors, setErrors] = useState<Record<string, string | undefined>>({});
  const [formError, setFormError] = useState<string | null>(null);

  const submit = async () => {
    const next: Record<string, string> = {};
    if (!values.firstName.trim()) next.firstName = t('auth.required');
    if (!values.lastName.trim()) next.lastName = t('auth.required');
    if (!EMAIL.test(values.email.trim())) next.email = t('auth.emailInvalid');
    if (picked.length === 0) next.roles = t('admin.staff.rolesRequired');
    if (picked.includes('STAFF') && !storeId) next.storeId = t('admin.staff.storeRequired');
    setErrors(next);
    if (Object.keys(next).length > 0) return;
    setFormError(null);
    try {
      const row = await action.mutateAsync({ kind: 'invite', input: {
        firstName: values.firstName.trim(), lastName: values.lastName.trim(), email: values.email.trim(), roles: picked,
        storeId: picked.includes('STAFF') ? Number(storeId) : undefined,
      } });
      toast.success(t('admin.staff.invited', { email: row.email }));
      onClose();
      void navigate(`/admin/staff/${row.id}`);
    } catch (e) {
      if (e instanceof ApiError && e.fieldErrors.length > 0) {
        setErrors(Object.fromEntries(e.fieldErrors.map((f) => [f.field.replace(/\[\d+\]$/, ''), f.message])));
      } else {
        setFormError(orderErrorMessage(t, e));
      }
    }
  };

  return (
    <Dialog open onClose={onClose} title={t('admin.staff.inviteTitle')} description={t('admin.staff.inviteIntro')}
      footer={
        <div className="flex flex-wrap justify-end gap-3">
          <Button variant="ghost" onClick={onClose}>{t('common.cancel')}</Button>
          <Button type="submit" form="invite-form" loading={action.isPending} icon={<Send className="size-4" aria-hidden="true" />}>
            {t('admin.staff.sendInvite')}
          </Button>
        </div>
      }>
      <form id="invite-form" noValidate className="grid gap-4 [&>*]:min-w-0" onSubmit={(event) => { event.preventDefault(); void submit(); }}>
        <FormAlert message={formError} />
        <div className="grid gap-4 sm:grid-cols-2 [&>*]:min-w-0">
          <TextField label={t('auth.register.firstName')} required maxLength={60} value={values.firstName} error={errors.firstName}
            onChange={(e) => setValues({ ...values, firstName: e.target.value })} />
          <TextField label={t('auth.register.lastName')} required maxLength={60} value={values.lastName} error={errors.lastName}
            onChange={(e) => setValues({ ...values, lastName: e.target.value })} />
        </div>
        <TextField label={t('auth.email')} type="email" required maxLength={254} value={values.email} error={errors.email}
          onChange={(e) => setValues({ ...values, email: e.target.value })} />
        {roles.isPending ? <Skeleton className="h-40 w-full" /> : roles.isError ? (
          <LoadError error={roles.error} onRetry={() => void roles.refetch()} />
        ) : (
          <AccessFields roles={roles.data} picked={picked} onPick={setPicked} storeId={storeId} onStore={setStoreId}
            errors={{ roles: errors.roles, storeId: errors.storeId }} />
        )}
      </form>
    </Dialog>
  );
}

export function StaffMemberPage() {
  const { t } = useTranslation();
  const { id = '' } = useParams();
  const member = useStaffMember(id);
  return (
    <div className="grid gap-6 [&>*]:min-w-0">
      <Link to="/admin/staff" className="inline-flex items-center gap-1 justify-self-start text-sm font-semibold hover:underline">
        <ArrowLeft className="size-4" aria-hidden="true" />
        {t('admin.staff.back')}
      </Link>
      {member.isPending ? (
        <div aria-busy="true" className="grid gap-4"><Skeleton className="h-10 w-72" /><Skeleton className="h-64 w-full" /></div>
      ) : member.isError ? (
        <LoadError error={member.error} onRetry={() => void member.refetch()} />
      ) : (
        <Member row={member.data} />
      )}
    </div>
  );
}

function Member({ row }: { row: StaffRow }) {
  const { t } = useTranslation();
  const action = useStaffAction();
  const [asking, setAsking] = useState<'disable' | 'resetTwoStep' | null>(null);
  const [error, setError] = useState<string | null>(null);

  const simple = (kind: 'resend' | 'enable', done: string) => {
    setError(null);
    action.mutate({ kind, id: row.id }, {
      onSuccess: () => toast.success(done),
      onError: (e) => setError(orderErrorMessage(t, e)),
    });
  };

  return (
    <>
      <AdminPageHeader title={`${row.firstName} ${row.lastName}`} description={row.email}
        actions={row.self ? undefined : (
          <>
            {row.status === 'INVITED' && (
              <Button variant="secondary" loading={action.isPending} icon={<MailPlus className="size-4" aria-hidden="true" />}
                onClick={() => simple('resend', t('admin.staff.resent', { email: row.email }))}>{t('admin.staff.resend')}</Button>
            )}
            {row.twoStep && (
              <Button variant="ghost" icon={<KeyRound className="size-4" aria-hidden="true" />} onClick={() => setAsking('resetTwoStep')}>
                {t('admin.staff.twoStepReset')}
              </Button>
            )}
            {row.status === 'DISABLED' ? (
              <Button variant="secondary" loading={action.isPending} icon={<RotateCcw className="size-4" aria-hidden="true" />}
                onClick={() => simple('enable', t('admin.staff.enabled', { name: row.firstName }))}>{t('admin.staff.enable')}</Button>
            ) : (
              <Button variant="ghost" icon={<Ban className="size-4" aria-hidden="true" />} onClick={() => setAsking('disable')}>
                {t('admin.staff.disable')}
              </Button>
            )}
          </>
        )} />
      <FormAlert message={error} />
      <Panel className="flex flex-wrap items-center gap-x-6 gap-y-2 p-4 text-sm">
        <Badge tone={TONES[row.status]}>{t(`admin.staffStatus.${row.status}`)}</Badge>
        {row.status === 'INVITED' && row.inviteExpiresAt && (
          <span>{new Date(row.inviteExpiresAt) > new Date()
            ? t('admin.staff.inviteExpires', { when: formatDateTime(row.inviteExpiresAt) })
            : t('admin.staff.inviteExpired')}</span>
        )}
        {row.status === 'DISABLED' && row.statusReason && <span>{row.statusReason}</span>}
        <span>{row.twoStep ? t('admin.staff.twoStepOn') : t('admin.staff.twoStepOff')}</span>
        <span className="text-steel">{t('admin.staff.lastSignInIs', {
          when: row.lastLoginAt ? formatDateTime(row.lastLoginAt) : t('admin.customers.never') })}</span>
      </Panel>
      <div className="grid gap-6 lg:grid-cols-2 [&>*]:min-w-0">
        {row.self ? (
          <Panel className="p-4 text-sm">{t('admin.staff.selfNote')}</Panel>
        ) : (
          <AccessPanel key={row.version} row={row} />
        )}
        <ActivityPanel row={row} />
      </div>
      {asking && <ReasonDialog key={asking} kind={asking} row={row} onClose={() => setAsking(null)} />}
    </>
  );
}

function AccessPanel({ row }: { row: StaffRow }) {
  const { t } = useTranslation();
  const roles = useStaffRoles();
  const action = useStaffAction();
  const [picked, setPicked] = useState<string[]>(row.roles);
  const [storeId, setStoreId] = useState(row.store ? String(row.store.id) : '');
  const [errors, setErrors] = useState<{ roles?: string; storeId?: string }>({});
  const [formError, setFormError] = useState<string | null>(null);

  const submit = async () => {
    const next: typeof errors = {};
    if (picked.length === 0) next.roles = t('admin.staff.rolesRequired');
    if (picked.includes('STAFF') && !storeId) next.storeId = t('admin.staff.storeRequired');
    setErrors(next);
    if (Object.keys(next).length > 0) return;
    setFormError(null);
    try {
      await action.mutateAsync({ kind: 'update', id: row.id, roles: picked, version: row.version,
        storeId: picked.includes('STAFF') ? Number(storeId) : undefined });
      toast.success(t('admin.staff.saved', { name: row.firstName }));
    } catch (e) {
      setFormError(orderErrorMessage(t, e));
    }
  };

  return (
    <Panel className="p-4">
      <form noValidate className="grid gap-4 [&>*]:min-w-0" onSubmit={(event) => { event.preventDefault(); void submit(); }}>
        <h2 className="font-display text-lg font-bold">{t('admin.staff.access')}</h2>
        <p className="text-sm text-steel">{t('admin.staff.accessHint')}</p>
        <FormAlert message={formError} />
        {roles.isPending ? <Skeleton className="h-40 w-full" /> : roles.isError ? (
          <LoadError error={roles.error} onRetry={() => void roles.refetch()} />
        ) : (
          <AccessFields roles={roles.data} picked={picked} onPick={setPicked} storeId={storeId} onStore={setStoreId} errors={errors} />
        )}
        <Button type="submit" loading={action.isPending} className="justify-self-start">{t('admin.save')}</Button>
      </form>
    </Panel>
  );
}

function ActivityPanel({ row }: { row: StaffRow }) {
  const { t } = useTranslation();
  const [page, setPage] = useState(1);
  const activity = useStaffActivity(row.id, page);
  return (
    <Panel className="grid content-start gap-3 p-4">
      <h2 className="font-display text-lg font-bold">{t('admin.staff.activity')}</h2>
      <p className="text-sm text-steel">{t('admin.staff.activityHint')}</p>
      {activity.isPending ? <Skeleton className="h-32 w-full" /> : activity.isError ? (
        <LoadError error={activity.error} onRetry={() => void activity.refetch()} />
      ) : activity.data.items.length === 0 ? (
        <p className="text-sm">{t('admin.staff.noActivity')}</p>
      ) : (
        <>
          <ol className="grid gap-3 text-sm">
            {activity.data.items.map((entry) => (
              <li key={entry.id} className="border-l-2 border-line pl-3">
                <p className="font-semibold">{entry.summary}</p>
                <p className="text-steel">{formatDateTime(entry.occurredAt)} · {entry.action}</p>
              </li>
            ))}
          </ol>
          <Pagination page={activity.data.page} pageSize={activity.data.pageSize} total={activity.data.total} onPage={setPage} />
        </>
      )}
    </Panel>
  );
}

/** The steps that need a reason for the audit log. */
function ReasonDialog({ kind, row, onClose }: { kind: 'disable' | 'resetTwoStep'; row: StaffRow; onClose: () => void }) {
  const { t } = useTranslation();
  const name = `${row.firstName} ${row.lastName}`;
  const text = kind === 'disable'
    ? { title: t('admin.staff.disableTitle', { name }), body: t('admin.staff.disableBody'), button: t('admin.staff.disable'),
      done: t('admin.staff.disabled', { name: row.firstName }) }
    : { title: t('admin.staff.twoStepResetTitle', { name }), body: t('admin.staff.twoStepResetBody'), button: t('admin.staff.twoStepResetConfirm'),
      done: t('admin.staff.twoStepResetDone', { name: row.firstName }) };
  const action = useStaffAction();
  const [reason, setReason] = useState('');
  const [error, setError] = useState<string | undefined>();
  const [formError, setFormError] = useState<string | null>(null);
  const submit = () => {
    const why = reason.trim();
    if (why.length < 3) {
      setError(t('admin.customers.reasonRequired'));
      return;
    }
    setError(undefined);
    setFormError(null);
    action.mutate({ kind, id: row.id, reason: why }, {
      onSuccess: () => {
        toast.success(text.done);
        onClose();
      },
      onError: (e) => setFormError(orderErrorMessage(t, e)),
    });
  };
  return (
    <Dialog open onClose={onClose} title={text.title} description={text.body}
      footer={
        <div className="flex flex-wrap justify-end gap-3">
          <Button variant="ghost" onClick={onClose}>{t('common.cancel')}</Button>
          <Button type="submit" form="reason-form" loading={action.isPending}>{text.button}</Button>
        </div>
      }>
      <form id="reason-form" noValidate className="grid gap-4" onSubmit={(event) => { event.preventDefault(); submit(); }}>
        <FormAlert message={formError} />
        <TextAreaField label={t('admin.customers.reason')} required rows={3} maxLength={300} value={reason} error={error}
          hint={t('admin.staff.disableHint')} onChange={(e) => setReason(e.target.value)} />
      </form>
    </Dialog>
  );
}
