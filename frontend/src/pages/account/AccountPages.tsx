import { useState } from 'react';
import { NavLink, Outlet } from 'react-router';
import { useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { z } from 'zod';
import { useTranslation } from 'react-i18next';
import { CircleAlert, MailWarning, MapPin, Plus } from 'lucide-react';
import { Badge } from '@/components/ui/Badge';
import { Button } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { Checkbox, PasswordField, SelectField, TextField } from '@/components/ui/Field';
import { EmptyState, ErrorState, Skeleton } from '@/components/ui/States';
import { toast } from '@/components/ui/toast-store';
import { ApiError } from '@/lib/api';
import { cn } from '@/lib/cn';
import { usePageTitle } from '@/lib/usePageTitle';
import { applyServerErrors, errorMessage } from '@/features/auth/formErrors';
import { useResendVerification, useSession } from '@/features/auth/queries';
import { RequireAuth } from '@/features/auth/RequireAuth';
import {
  useAddresses,
  useChangePassword,
  useDeleteAddress,
  useMakeDefaultAddress,
  useProfile,
  useSaveAddress,
  useUpdateProfile,
} from '@/features/account/queries';
import { PROVINCES, type Address, type AddressInput, type Profile } from '@/features/account/types';

const PHONE = /^$|^\+?[0-9 ()-]{7,20}$/;

function FormAlert({ message }: { message: string | null }) {
  if (!message) return null;
  return (
    <p role="alert" className="flex items-start gap-2 rounded-control border border-brick p-3 text-sm font-medium text-brick">
      <CircleAlert className="mt-0.5 size-4 shrink-0" aria-hidden="true" />
      {message}
    </p>
  );
}

// ------------------------------------------------------------------ layout

/** /account: side navigation on desktop, a row of tabs on phones. Only built sections are listed. */
export function AccountLayout() {
  return (
    <RequireAuth>
      <AccountFrame />
    </RequireAuth>
  );
}

function AccountFrame() {
  const { t } = useTranslation();
  const { data } = useSession();
  const user = data?.user;
  const sections = [
    { to: '/account', label: t('account.nav.profile'), end: true },
    { to: '/account/addresses', label: t('account.nav.addresses'), end: false },
    { to: '/account/security', label: t('account.nav.security'), end: false },
  ];
  return (
    <div className="mx-auto max-w-6xl px-4 py-8 sm:px-8 lg:py-12">
      <p className="text-sm font-semibold uppercase tracking-wide text-steel">{t('account.title')}</p>
      {user && !user.emailVerified && <VerifyBanner email={user.email} />}
      <div className="mt-6 grid gap-8 lg:grid-cols-[14rem_1fr] lg:gap-12">
        <nav aria-label={t('account.navLabel')}>
          <ul className="flex gap-1 overflow-x-auto border-b border-line lg:flex-col lg:border-b-0">
            {sections.map((s) => (
              <li key={s.to}>
                <NavLink
                  to={s.to}
                  end={s.end}
                  className={({ isActive }) =>
                    cn(
                      'block whitespace-nowrap px-3 py-3 text-sm font-semibold lg:border-l-4 lg:py-2.5',
                      isActive
                        ? 'border-b-2 border-ink text-ink lg:border-b-0 lg:border-curb lg:bg-offwhite'
                        : 'border-transparent text-steel hover:text-ink',
                    )
                  }
                >
                  {s.label}
                </NavLink>
              </li>
            ))}
          </ul>
        </nav>
        <div className="min-w-0">
          <Outlet />
        </div>
      </div>
    </div>
  );
}

function VerifyBanner({ email }: { email: string }) {
  const { t } = useTranslation();
  const resend = useResendVerification();
  const [sent, setSent] = useState(false);
  return (
    <div className="mt-4 flex flex-col gap-3 rounded-card border border-ink bg-curb/15 p-4 sm:flex-row sm:items-center">
      <MailWarning className="size-6 shrink-0" aria-hidden="true" />
      <p className="flex-1 text-sm">{t('auth.banner.text', { email })}</p>
      {sent ? (
        <p role="status" className="text-sm font-semibold text-moss">{t('auth.banner.sent')}</p>
      ) : (
        <Button
          variant="secondary"
          size="sm"
          loading={resend.isPending}
          onClick={() =>
            resend.mutate(undefined, {
              onSuccess: () => setSent(true),
              onError: (error) => toast.error(errorMessage(t, error)),
            })
          }
        >
          {t('auth.banner.resend')}
        </Button>
      )}
    </div>
  );
}

function SectionHeader({ title, intro, action }: { title: string; intro?: string; action?: React.ReactNode }) {
  usePageTitle(title);
  return (
    <div className="mb-6 flex flex-wrap items-end justify-between gap-4">
      <div>
        <h1 className="text-3xl">{title}</h1>
        {intro && <p className="mt-2 max-w-xl text-steel">{intro}</p>}
      </div>
      {action}
    </div>
  );
}

function LoadError({ error, onRetry }: { error: unknown; onRetry: () => void }) {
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

// ------------------------------------------------------------------ profile

export function ProfilePage() {
  const { t } = useTranslation();
  const profile = useProfile();
  return (
    <section>
      <SectionHeader title={t('account.profile.title')} />
      {profile.isPending ? (
        <div aria-busy="true" className="grid max-w-xl gap-5">
          {[0, 1, 2, 3].map((i) => <Skeleton key={i} className="h-16" />)}
        </div>
      ) : profile.isError ? (
        <LoadError error={profile.error} onRetry={() => void profile.refetch()} />
      ) : (
        <ProfileForm profile={profile.data} />
      )}
    </section>
  );
}

function ProfileForm({ profile }: { profile: Profile }) {
  const { t } = useTranslation();
  const update = useUpdateProfile();
  const [formError, setFormError] = useState<string | null>(null);
  const schema = z.object({
    firstName: z.string().trim().min(1, t('auth.required')).max(60),
    lastName: z.string().trim().min(1, t('auth.required')).max(60),
    phone: z.string().trim().max(20).regex(PHONE, t('account.profile.phoneInvalid')),
    birthDate: z
      .string()
      .refine((v) => v === '' || (v >= '1900-01-01' && new Date(v) < new Date()), t('account.profile.birthDateInvalid')),
  });
  type Values = z.infer<typeof schema>;
  const { register, handleSubmit, formState, setError, reset } = useForm<Values>({
    resolver: zodResolver(schema),
    defaultValues: {
      firstName: profile.firstName,
      lastName: profile.lastName,
      phone: profile.phone ?? '',
      birthDate: profile.birthDate ?? '',
    },
  });

  const onSubmit = handleSubmit(async (values) => {
    setFormError(null);
    try {
      const saved = await update.mutateAsync({
        firstName: values.firstName,
        lastName: values.lastName,
        phone: values.phone || null,
        birthDate: values.birthDate || null,
      });
      reset({ firstName: saved.firstName, lastName: saved.lastName, phone: saved.phone ?? '', birthDate: saved.birthDate ?? '' });
      toast.success(t('account.profile.saved'));
    } catch (error) {
      setFormError(applyServerErrors(t, error, setError, ['firstName', 'lastName', 'phone', 'birthDate']));
    }
  });

  return (
    <form noValidate onSubmit={onSubmit} className="grid max-w-xl gap-5">
      <FormAlert message={formError} />
      <div>
        <p className="text-sm font-semibold">{t('account.profile.email')}</p>
        <p className="mt-1.5 flex flex-wrap items-center gap-2">
          <span className="break-all">{profile.email}</span>
          <Badge tone={profile.emailVerified ? 'success' : 'neutral'}>
            {profile.emailVerified ? t('account.profile.verified') : t('account.profile.unverified')}
          </Badge>
        </p>
        <p className="mt-1 text-sm text-steel">{t('account.profile.emailHint')}</p>
      </div>
      <div className="grid gap-5 sm:grid-cols-2">
        <TextField label={t('account.profile.firstName')} autoComplete="given-name" required
          error={formState.errors.firstName?.message} {...register('firstName')} />
        <TextField label={t('account.profile.lastName')} autoComplete="family-name" required
          error={formState.errors.lastName?.message} {...register('lastName')} />
      </div>
      <TextField label={t('account.profile.phone')} type="tel" autoComplete="tel"
        error={formState.errors.phone?.message} {...register('phone')} />
      <TextField label={t('account.profile.birthDate')} type="date" autoComplete="bday" min="1900-01-01"
        error={formState.errors.birthDate?.message} {...register('birthDate')} />
      <div>
        <Button type="submit" loading={update.isPending}>{t('account.profile.save')}</Button>
      </div>
    </form>
  );
}

// ------------------------------------------------------------------ addresses

export function AddressesPage() {
  const { t } = useTranslation();
  const addresses = useAddresses();
  const [editing, setEditing] = useState<Address | 'new' | null>(null);
  const [deleting, setDeleting] = useState<Address | null>(null);
  const addButton = (
    <Button icon={<Plus className="size-4" aria-hidden="true" />} onClick={() => setEditing('new')}>
      {t('account.addresses.add')}
    </Button>
  );

  return (
    <section>
      <SectionHeader
        title={t('account.addresses.title')}
        intro={t('account.addresses.intro')}
        action={addresses.data && addresses.data.length > 0 ? addButton : undefined}
      />
      {addresses.isPending ? (
        <div aria-busy="true" className="grid gap-4 md:grid-cols-2">
          {[0, 1].map((i) => <Skeleton key={i} className="h-44" />)}
        </div>
      ) : addresses.isError ? (
        <LoadError error={addresses.error} onRetry={() => void addresses.refetch()} />
      ) : addresses.data.length === 0 ? (
        <EmptyState
          className="rounded-card border border-line"
          icon={<MapPin className="size-8" aria-hidden="true" />}
          title={t('account.addresses.emptyTitle')}
          body={t('account.addresses.emptyBody')}
          action={addButton}
        />
      ) : (
        <ul className="grid gap-4 md:grid-cols-2">
          {addresses.data.map((address) => (
            <AddressCard key={address.id} address={address} onEdit={() => setEditing(address)} onDelete={() => setDeleting(address)} />
          ))}
        </ul>
      )}

      <Dialog
        open={editing !== null}
        onClose={() => setEditing(null)}
        title={editing === 'new' ? t('account.addresses.addTitle') : t('account.addresses.editTitle')}
      >
        {editing !== null && (
          <AddressForm
            address={editing === 'new' ? undefined : editing}
            isFirst={(addresses.data?.length ?? 0) === 0}
            onDone={() => setEditing(null)}
          />
        )}
      </Dialog>
      <DeleteAddressDialog address={deleting} onClose={() => setDeleting(null)} />
    </section>
  );
}

function AddressCard({ address, onEdit, onDelete }: { address: Address; onEdit: () => void; onDelete: () => void }) {
  const { t } = useTranslation();
  const makeDefault = useMakeDefaultAddress();
  const name = `${address.firstName} ${address.lastName}`;
  return (
    <li className={cn('flex flex-col rounded-card border p-5', address.isDefault ? 'border-ink' : 'border-line')}>
      <div className="flex items-start justify-between gap-3">
        <p className="font-semibold">{name}</p>
        {address.isDefault && <Badge tone="accent">{t('account.addresses.default')}</Badge>}
      </div>
      <address className="mt-2 flex-1 text-sm not-italic leading-6 text-steel">
        {address.company && <>{address.company}<br /></>}
        {address.line1}
        {address.line2 && <>, {address.line2}</>}
        <br />
        {address.city} {address.province} {address.postalCode}
        <br />
        {t('account.addresses.country')}
        {address.phone && <><br />{address.phone}</>}
      </address>
      <div className="mt-4 flex flex-wrap gap-2 border-t border-line pt-4">
        <Button variant="ghost" size="sm" onClick={onEdit} aria-label={`${t('account.addresses.edit')}: ${address.line1}`}>
          {t('account.addresses.edit')}
        </Button>
        <Button variant="ghost" size="sm" onClick={onDelete} aria-label={`${t('account.addresses.delete')}: ${address.line1}`}>
          {t('account.addresses.delete')}
        </Button>
        {!address.isDefault && (
          <Button
            variant="ghost"
            size="sm"
            loading={makeDefault.isPending}
            aria-label={`${t('account.addresses.makeDefault')}: ${address.line1}`}
            onClick={() =>
              makeDefault.mutate(address.id, {
                onSuccess: () => toast.success(t('account.addresses.defaultSet')),
                onError: (error) => toast.error(errorMessage(t, error)),
              })
            }
          >
            {t('account.addresses.makeDefault')}
          </Button>
        )}
      </div>
    </li>
  );
}

function AddressForm({ address, isFirst, onDone }: { address: Address | undefined; isFirst: boolean; onDone: () => void }) {
  const { t } = useTranslation();
  const save = useSaveAddress();
  const [formError, setFormError] = useState<string | null>(null);
  const required = z.string().trim().min(1, t('auth.required'));
  const schema = z.object({
    firstName: required.max(60),
    lastName: required.max(60),
    company: z.string().trim().max(100),
    line1: required.max(120),
    line2: z.string().trim().max(120),
    city: required.max(80),
    province: z.enum(PROVINCES, { error: t('auth.required') }),
    postalCode: z
      .string()
      .trim()
      .regex(/^[ABCEGHJ-NPRSTVXY]\d[ABCEGHJ-NPRSTV-Z][ -]?\d[ABCEGHJ-NPRSTV-Z]\d$/i, t('account.addresses.postalCodeInvalid')),
    phone: z.string().trim().max(20).regex(PHONE, t('account.profile.phoneInvalid')),
    makeDefault: z.boolean(),
  });
  type Values = z.infer<typeof schema>;
  const { register, handleSubmit, formState, setError } = useForm<Values>({
    resolver: zodResolver(schema),
    defaultValues: {
      firstName: address?.firstName ?? '',
      lastName: address?.lastName ?? '',
      company: address?.company ?? '',
      line1: address?.line1 ?? '',
      line2: address?.line2 ?? '',
      city: address?.city ?? '',
      province: (address?.province as Values['province'] | undefined) ?? ('' as Values['province']),
      postalCode: address?.postalCode ?? '',
      phone: address?.phone ?? '',
      makeDefault: address?.isDefault ?? false,
    },
  });
  const e = formState.errors;

  const onSubmit = handleSubmit(async (values) => {
    setFormError(null);
    try {
      const input: AddressInput = values;
      await save.mutateAsync(address ? { id: address.id, input } : { input });
      toast.success(t('account.addresses.saved'));
      onDone();
    } catch (error) {
      setFormError(
        applyServerErrors(t, error, setError, [
          'firstName', 'lastName', 'company', 'line1', 'line2', 'city', 'province', 'postalCode', 'phone',
        ]),
      );
    }
  });

  const provinceOptions = [
    { value: '', label: t('account.addresses.choose') },
    ...PROVINCES.map((code) => ({ value: code, label: t(`account.provinces.${code}`) })),
  ];

  return (
    <form noValidate onSubmit={onSubmit} className="grid gap-4">
      <FormAlert message={formError} />
      <div className="grid gap-4 sm:grid-cols-2">
        <TextField label={t('account.addresses.firstName')} autoComplete="given-name" required error={e.firstName?.message} {...register('firstName')} />
        <TextField label={t('account.addresses.lastName')} autoComplete="family-name" required error={e.lastName?.message} {...register('lastName')} />
      </div>
      <TextField label={t('account.addresses.company')} autoComplete="organization" error={e.company?.message} {...register('company')} />
      <TextField label={t('account.addresses.line1')} autoComplete="address-line1" required error={e.line1?.message} {...register('line1')} />
      <TextField label={t('account.addresses.line2')} autoComplete="address-line2" error={e.line2?.message} {...register('line2')} />
      <div className="grid gap-4 sm:grid-cols-2">
        <TextField label={t('account.addresses.city')} autoComplete="address-level2" required error={e.city?.message} {...register('city')} />
        <SelectField label={t('account.addresses.province')} autoComplete="address-level1" required options={provinceOptions}
          error={e.province?.message} {...register('province')} />
      </div>
      <div className="grid gap-4 sm:grid-cols-2">
        <TextField label={t('account.addresses.postalCode')} autoComplete="postal-code" required
          hint={t('account.addresses.postalCodeHint')} error={e.postalCode?.message} {...register('postalCode')} />
        <TextField label={t('account.addresses.phone')} type="tel" autoComplete="tel" error={e.phone?.message} {...register('phone')} />
      </div>
      {!isFirst && !address?.isDefault && <Checkbox label={t('account.addresses.useAsDefault')} {...register('makeDefault')} />}
      <div className="flex flex-wrap gap-3 pt-2">
        <Button type="submit" loading={save.isPending}>{t('account.addresses.save')}</Button>
        <Button variant="ghost" onClick={onDone}>{t('account.addresses.cancel')}</Button>
      </div>
    </form>
  );
}

function DeleteAddressDialog({ address, onClose }: { address: Address | null; onClose: () => void }) {
  const { t } = useTranslation();
  const remove = useDeleteAddress();
  return (
    <Dialog
      open={address !== null}
      onClose={onClose}
      title={t('account.addresses.deleteTitle')}
      description={address ? t('account.addresses.deleteBody', { line: address.line1 }) : undefined}
      footer={
        <div className="flex flex-wrap justify-end gap-3">
          <Button variant="ghost" onClick={onClose}>{t('account.addresses.cancel')}</Button>
          <Button
            variant="danger"
            loading={remove.isPending}
            onClick={() =>
              address &&
              remove.mutate(address.id, {
                onSuccess: () => {
                  toast.success(t('account.addresses.deleted'));
                  onClose();
                },
                onError: (error) => toast.error(errorMessage(t, error)),
              })
            }
          >
            {t('account.addresses.confirmDelete')}
          </Button>
        </div>
      }
    >
      {null}
    </Dialog>
  );
}

// ------------------------------------------------------------------ password

export function SecurityPage() {
  const { t } = useTranslation();
  const change = useChangePassword();
  const [formError, setFormError] = useState<string | null>(null);
  const schema = z
    .object({
      currentPassword: z.string().min(1, t('auth.required')),
      newPassword: z.string().min(12, t('auth.password.tooShort')).max(64, t('auth.password.tooLong')),
      confirm: z.string(),
    })
    .refine((v) => v.newPassword === v.confirm, { path: ['confirm'], message: t('auth.reset.mismatch') });
  type Values = z.infer<typeof schema>;
  const { register, handleSubmit, formState, setError, reset } = useForm<Values>({
    resolver: zodResolver(schema),
    defaultValues: { currentPassword: '', newPassword: '', confirm: '' },
  });

  const onSubmit = handleSubmit(async ({ currentPassword, newPassword }) => {
    setFormError(null);
    try {
      await change.mutateAsync({ currentPassword, newPassword });
      reset();
      toast.success(t('account.security.saved'));
    } catch (error) {
      setFormError(applyServerErrors(t, error, setError, ['currentPassword', 'newPassword']));
    }
  });

  const passwordLabels = { showLabel: t('auth.password.show'), hideLabel: t('auth.password.hide') };
  return (
    <section>
      <SectionHeader title={t('account.security.title')} intro={t('account.security.intro')} />
      <form noValidate onSubmit={onSubmit} className="grid max-w-md gap-5">
        <FormAlert message={formError} />
        <PasswordField label={t('account.security.current')} autoComplete="current-password" required {...passwordLabels}
          error={formState.errors.currentPassword?.message} {...register('currentPassword')} />
        <PasswordField label={t('account.security.new')} autoComplete="new-password" required {...passwordLabels}
          hint={t('auth.register.passwordHint')} error={formState.errors.newPassword?.message} {...register('newPassword')} />
        <PasswordField label={t('account.security.confirm')} autoComplete="new-password" required {...passwordLabels}
          error={formState.errors.confirm?.message} {...register('confirm')} />
        <div>
          <Button type="submit" loading={change.isPending}>{t('account.security.save')}</Button>
        </div>
      </form>
    </section>
  );
}
