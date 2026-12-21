import { useState } from 'react';
import { Link, NavLink, Outlet } from 'react-router';
import { useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { z } from 'zod';
import { useTranslation } from 'react-i18next';
import { Bell, CircleAlert, Heart, MailWarning, MapPin, Plus, ShieldCheck, X } from 'lucide-react';
import { Badge } from '@/components/ui/Badge';
import { Button } from '@/components/ui/Button';
import { buttonClasses } from '@/components/ui/buttonStyles';
import { Dialog } from '@/components/ui/Dialog';
import { Checkbox, PasswordField, SelectField, TextField } from '@/components/ui/Field';
import { EmptyState, ErrorState, Skeleton } from '@/components/ui/States';
import { toast } from '@/components/ui/toast-store';
import { ApiError } from '@/lib/api';
import { cn } from '@/lib/cn';
import { usePageTitle } from '@/lib/usePageTitle';
import { applyServerErrors, errorMessage } from '@/features/auth/formErrors';
import { MfaSetupFlow, RecoveryCodesPanel } from '@/features/auth/MfaSetup';
import { useMfaStatus, useNewRecoveryCodes, useResendVerification, useSession } from '@/features/auth/queries';
import { Price } from '@/features/catalog/components/Price';
import { ProductImage } from '@/features/catalog/components/ProductImage';
import { useMoveToBag, useRemoveFromWishlist, useWishlist } from '@/features/wishlist/queries';
import { bagErrorMessage } from '@/features/cart/errors';
import type { WishlistItem } from '@/features/wishlist/types';
import { ReleaseStatusBadge } from '@/features/releases/ReleasePanel';
import { formatReleaseTime } from '@/features/releases/format';
import { useForgetReminder, useReminders } from '@/features/releases/queries';
import type { Reminder } from '@/features/releases/types';
import { RequireAuth } from '@/features/auth/RequireAuth';
import {
  useAddresses,
  useChangeEmail,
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
    { to: '/account/orders', label: t('account.nav.orders'), end: false },
    ...(user?.permissions.includes('rewards.use') ? [{ to: '/account/rewards', label: t('account.nav.rewards'), end: false }] : []),
    ...(user?.permissions.includes('returns.request') ? [{ to: '/account/returns', label: t('account.nav.returns'), end: false }] : []),
    ...(user?.permissions.includes('support.use') ? [{ to: '/account/support', label: t('account.nav.support'), end: false }] : []),
    ...(user?.permissions.includes('account.manage') ? [{ to: '/account/notifications', label: t('account.nav.notifications'), end: false }] : []),
    { to: '/account/addresses', label: t('account.nav.addresses'), end: false },
    ...(user?.permissions.includes('wishlist.manage')
      ? [
          { to: '/account/wishlist', label: t('account.nav.wishlist'), end: false },
          { to: '/account/reminders', label: t('account.nav.reminders'), end: false },
        ]
      : []),
    ...(user?.permissions.includes('review.write') ? [{ to: '/account/reviews', label: t('account.nav.reviews'), end: false }] : []),
    { to: '/account/security', label: t('account.nav.security'), end: false },
    ...(user?.permissions.includes('account.manage') ? [{ to: '/account/privacy', label: t('account.nav.privacy'), end: false }] : []),
  ];
  return (
    <div className="mx-auto max-w-6xl px-4 py-8 sm:px-8 lg:py-12">
      <p className="text-sm font-semibold uppercase tracking-wide text-steel">{t('account.title')}</p>
      {user && !user.emailVerified && <VerifyBanner email={user.email} />}
      <div className="mt-6 grid grid-cols-[minmax(0,1fr)] gap-8 lg:grid-cols-[14rem_minmax(0,1fr)] lg:gap-12">
        <nav aria-label={t('account.navLabel')} className="min-w-0">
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
    <div className="grid max-w-xl gap-5">
      {/* Outside the form: the change-email dialog has a form of its own. */}
      <div>
        <p className="text-sm font-semibold">{t('account.profile.email')}</p>
        <p className="mt-1.5 flex flex-wrap items-center gap-2">
          <span className="break-all">{profile.email}</span>
          <Badge tone={profile.emailVerified ? 'success' : 'neutral'}>
            {profile.emailVerified ? t('account.profile.verified') : t('account.profile.unverified')}
          </Badge>
        </p>
        <ChangeEmail />
      </div>
    <form noValidate onSubmit={onSubmit} className="grid gap-5">
      <FormAlert message={formError} />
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
    </div>
  );
}

function ChangeEmail() {
  const { t } = useTranslation();
  const [open, setOpen] = useState(false);
  const [sentTo, setSentTo] = useState<string | null>(null);
  const change = useChangeEmail();
  const [formError, setFormError] = useState<string | null>(null);
  const schema = z.object({
    newEmail: z.string().trim().min(1, t('auth.required')).max(254).email(t('auth.emailInvalid')),
    currentPassword: z.string().min(1, t('auth.required')).max(200),
  });
  type Values = z.infer<typeof schema>;
  const { register, handleSubmit, formState, setError, reset } = useForm<Values>({
    resolver: zodResolver(schema),
    defaultValues: { newEmail: '', currentPassword: '' },
  });
  const close = () => {
    setOpen(false);
    setSentTo(null);
    setFormError(null);
    reset();
  };

  const onSubmit = handleSubmit(async (values) => {
    setFormError(null);
    try {
      await change.mutateAsync(values);
      setSentTo(values.newEmail);
    } catch (error) {
      setFormError(applyServerErrors(t, error, setError, ['newEmail', 'currentPassword']));
    }
  });

  return (
    <>
      <Button variant="secondary" size="sm" className="mt-3" onClick={() => setOpen(true)} aria-haspopup="dialog">
        {t('account.email.change')}
      </Button>
      <Dialog open={open} onClose={close} title={t('account.email.title')}
        description={sentTo ? undefined : t('account.email.intro')}>
        {sentTo ? (
          <div role="status" className="grid gap-5">
            <p>{t('account.email.sent', { email: sentTo })}</p>
            <div><Button onClick={close}>{t('account.email.done')}</Button></div>
          </div>
        ) : (
          <form noValidate onSubmit={onSubmit} className="grid gap-5">
            <FormAlert message={formError} />
            <TextField label={t('account.email.newEmail')} type="email" autoComplete="email" required
              error={formState.errors.newEmail?.message} {...register('newEmail')} />
            <PasswordField label={t('account.security.current')} autoComplete="current-password" required
              showLabel={t('auth.password.show')} hideLabel={t('auth.password.hide')}
              error={formState.errors.currentPassword?.message} {...register('currentPassword')} />
            <div className="flex flex-wrap gap-3">
              <Button type="submit" loading={change.isPending}>{t('account.email.submit')}</Button>
              <Button variant="ghost" onClick={close}>{t('account.addresses.cancel')}</Button>
            </div>
          </form>
        )}
      </Dialog>
    </>
  );
}

// ------------------------------------------------------------------ wishlist

export function WishlistPage() {
  const { t } = useTranslation();
  const wishlist = useWishlist();
  return (
    <section>
      <SectionHeader title={t('wishlist.title')} intro={t('wishlist.intro')} />
      {wishlist.isPending ? (
        <div aria-busy="true" className="grid gap-4 sm:grid-cols-2 xl:grid-cols-3">
          {[0, 1, 2].map((i) => <Skeleton key={i} className="h-80" />)}
        </div>
      ) : wishlist.isError ? (
        <LoadError error={wishlist.error} onRetry={() => void wishlist.refetch()} />
      ) : wishlist.data.items.length === 0 ? (
        <EmptyState
          className="rounded-card border border-line"
          icon={<Heart className="size-8" aria-hidden="true" />}
          title={t('wishlist.emptyTitle')}
          body={t('wishlist.emptyBody')}
          action={<Link to="/new-arrivals" className={buttonClasses('primary')}>{t('wishlist.browse')}</Link>}
        />
      ) : (
        <>
          <p className="mb-4 text-sm text-steel">
            {t('wishlist.count', { count: wishlist.data.items.length, limit: wishlist.data.limit })}
          </p>
          <ul className="grid gap-4 sm:grid-cols-2 xl:grid-cols-3">
            {wishlist.data.items.map((item) => <WishlistCard key={item.id} item={item} />)}
          </ul>
        </>
      )}
    </section>
  );
}

const STATE_KEYS = {
  AVAILABLE: 'wishlist.state.available',
  SIZE_SOLD_OUT: 'wishlist.state.sizeSoldOut',
  SOLD_OUT: 'wishlist.state.soldOut',
  COMING_SOON: 'wishlist.state.comingSoon',
  UNAVAILABLE: 'wishlist.state.unavailable',
} as const;

function WishlistCard({ item }: { item: WishlistItem }) {
  const { t } = useTranslation();
  const remove = useRemoveFromWishlist();
  const move = useMoveToBag();
  const title = `${item.brand} ${item.name}`;
  const href = item.slug ? `/products/${item.slug}?colour=${encodeURIComponent(item.styleCode)}` : null;
  return (
    <li className="relative flex flex-col rounded-card border border-line">
      <div className="aspect-square bg-offwhite">
        {item.image ? (
          <ProductImage image={item.image} sizes="(min-width: 1280px) 22vw, (min-width: 640px) 40vw, 90vw" alt="" />
        ) : null}
      </div>
      <div className="flex flex-1 flex-col gap-1.5 p-4">
        <p className="text-sm font-semibold text-steel">{item.brand}</p>
        <h3 className="text-base font-bold">
          {href ? <Link to={href} className="underline-offset-4 hover:underline">{item.name}</Link> : item.name}
        </h3>
        <p className="text-sm text-steel">
          {item.colourway}{item.size ? ` · ${t('wishlist.size', { size: item.size })}` : ''}
        </p>
        {item.price !== undefined && item.regularPrice !== undefined && (
          <Price price={item.price} regularPrice={item.regularPrice} discountPercent={item.discountPercent} />
        )}
        <div className="mt-auto pt-2">
          <Badge tone={item.state === 'AVAILABLE' ? 'success' : item.state === 'COMING_SOON' ? 'accent' : 'neutral'}>
            {t(STATE_KEYS[item.state])}
          </Badge>
          {item.sku && item.state === 'AVAILABLE' && (
            <Button variant="secondary" size="sm" fullWidth className="mt-3" loading={move.isPending}
              aria-label={t('wishlist.moveToBagLabel', { name: title })}
              onClick={() => move.mutate(item.id, {
                onSuccess: () => toast.success(t('wishlist.movedToBag')),
                onError: (error) => toast.error(bagErrorMessage(t, error)),
              })}>
              {t('wishlist.moveToBag')}
            </Button>
          )}
        </div>
      </div>
      <Button variant="ghost" size="sm" className="absolute right-2 top-2 bg-paper" loading={remove.isPending}
        aria-label={t('wishlist.removeLabel', { name: title })}
        onClick={() => remove.mutate(item.id, {
          onSuccess: () => toast.info(t('wishlist.removed')),
          onError: (error) => toast.error(errorMessage(t, error)),
        })}>
        <X className="size-4" aria-hidden="true" />
      </Button>
    </li>
  );
}

// ------------------------------------------------------------------ reminders

/** Release and restock reminders ("Notify me"), each sent once by email. */
export function RemindersPage() {
  const { t } = useTranslation();
  const reminders = useReminders();
  return (
    <section>
      <SectionHeader title={t('reminders.title')} intro={t('reminders.intro')} />
      {reminders.isPending ? (
        <div aria-busy="true" className="flex flex-col gap-3">
          {[0, 1].map((i) => <Skeleton key={i} className="h-28" />)}
        </div>
      ) : reminders.isError ? (
        <LoadError error={reminders.error} onRetry={() => void reminders.refetch()} />
      ) : reminders.data.items.length === 0 ? (
        <EmptyState
          className="rounded-card border border-line"
          icon={<Bell className="size-8" aria-hidden="true" />}
          title={t('reminders.emptyTitle')}
          body={t('reminders.emptyBody')}
          action={<Link to="/releases" className={buttonClasses('primary')}>{t('reminders.browse')}</Link>}
        />
      ) : (
        <ul className="flex flex-col divide-y divide-line rounded-card border border-line">
          {reminders.data.items.map((r) => <ReminderRow key={r.id} reminder={r} />)}
        </ul>
      )}
    </section>
  );
}

function ReminderRow({ reminder: r }: { reminder: Reminder }) {
  const { t } = useTranslation();
  const forget = useForgetReminder();
  const title = `${r.brand} ${r.productName}`;
  const href = r.slug ? `/products/${r.slug}?colour=${encodeURIComponent(r.styleCode)}` : null;
  return (
    <li className="flex items-center gap-4 p-4">
      <div className="size-20 shrink-0 bg-offwhite">
        {r.image ? <ProductImage image={r.image} sizes="5rem" alt="" /> : null}
      </div>
      <div className="flex min-w-0 flex-1 flex-col gap-1">
        <p className="text-xs font-bold uppercase tracking-wider text-steel">
          {r.kind === 'RELEASE' ? t('reminders.kindRelease') : t('reminders.kindRestock')}
        </p>
        <h3 className="font-semibold">
          {href ? <Link to={href} className="underline-offset-4 hover:underline">{title}</Link> : title}
        </h3>
        <p className="text-sm text-steel">
          {r.colourway}{r.size ? ` · ${t('wishlist.size', { size: r.size })}` : ''}
        </p>
        {r.kind === 'RELEASE' && r.releaseAt && (
          <p className="flex flex-wrap items-center gap-2 text-sm">
            {r.status && <ReleaseStatusBadge status={r.status} />}
            {r.status !== 'DELAYED' && <time dateTime={r.releaseAt}>{formatReleaseTime(r.releaseAt)}</time>}
          </p>
        )}
      </div>
      <Button variant="ghost" size="sm" loading={forget.isPending}
        aria-label={t('reminders.removeLabel', { name: title })}
        onClick={() => forget.mutate(r.id, {
          onSuccess: () => toast.info(t('reminders.removed')),
          onError: (error) => toast.error(errorMessage(t, error)),
        })}>
        <X className="size-4" aria-hidden="true" />
      </Button>
    </li>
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
    <>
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
    <TwoStepSection />
    </>
  );
}

/** Staff only: the authenticator app and recovery codes. */
function TwoStepSection() {
  const { t } = useTranslation();
  const { data } = useSession();
  const isStaff = data?.user !== undefined && data.user.mfa !== 'NOT_REQUIRED';
  const status = useMfaStatus(isStaff);
  const newCodes = useNewRecoveryCodes();
  const [mode, setMode] = useState<'view' | 'codes' | 'replace'>('view');
  if (!isStaff) return null;

  const done = () => {
    setMode('view');
    newCodes.reset();
    void status.refetch();
  };

  return (
    <section aria-labelledby="two-step-title" className="mt-12 border-t border-line pt-10">
      <div className="mb-6">
        <h2 id="two-step-title" className="text-2xl">{t('account.twoStep.title')}</h2>
        <p className="mt-2 max-w-xl text-steel">{t('account.twoStep.intro')}</p>
      </div>
      {status.isPending ? (
        <Skeleton className="h-24 max-w-md" />
      ) : status.isError ? (
        <LoadError error={status.error} onRetry={() => void status.refetch()} />
      ) : mode === 'codes' && newCodes.data ? (
        <RecoveryCodesPanel codes={newCodes.data} onDone={done} doneLabel={t('account.twoStep.done')} />
      ) : mode === 'replace' ? (
        <div className="grid gap-4">
          <MfaSetupFlow onDone={done} doneLabel={t('account.twoStep.done')} />
          <div><Button variant="ghost" onClick={() => setMode('view')}>{t('account.addresses.cancel')}</Button></div>
        </div>
      ) : (
        <div className="grid max-w-xl gap-5">
          <p className="flex items-center gap-2 font-semibold">
            <ShieldCheck className="size-5 text-moss" aria-hidden="true" />
            {t('account.twoStep.on')}
          </p>
          <p className={cn('text-sm', status.data.recoveryCodesLeft <= 3 ? 'font-semibold text-brick' : 'text-steel')}>
            {t('account.twoStep.codesLeft', { count: status.data.recoveryCodesLeft })}
          </p>
          <div className="flex flex-wrap gap-3">
            <Button variant="secondary" loading={newCodes.isPending}
              onClick={() => newCodes.mutate(undefined, {
                onSuccess: () => setMode('codes'),
                onError: (error) => toast.error(errorMessage(t, error)),
              })}>
              {t('account.twoStep.newCodes')}
            </Button>
            <Button variant="secondary" onClick={() => setMode('replace')}>{t('account.twoStep.replace')}</Button>
          </div>
        </div>
      )}
    </section>
  );
}
