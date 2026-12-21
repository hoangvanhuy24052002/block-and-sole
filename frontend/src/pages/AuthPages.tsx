import { useEffect, useState, type ReactNode } from 'react';
import { Link, Navigate, useNavigate, useSearchParams } from 'react-router';
import { useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { z } from 'zod';
import { useTranslation } from 'react-i18next';
import { CircleAlert, MailCheck } from 'lucide-react';
import { Button } from '@/components/ui/Button';
import { buttonClasses } from '@/components/ui/buttonStyles';
import { Checkbox, PasswordField, TextField } from '@/components/ui/Field';
import { Skeleton } from '@/components/ui/States';
import { toast } from '@/components/ui/toast-store';
import { applyServerErrors, errorMessage } from '@/features/auth/formErrors';
import { MfaSetupFlow } from '@/features/auth/MfaSetup';
import { CODE_INPUT, useCodeSchema } from '@/features/auth/mfaCode';
import {
  useAcceptInvitation,
  useConfirmEmailChange,
  useForgotPassword,
  useLogin,
  useLogout,
  useRegister,
  useResetPassword,
  useSession,
  useVerifyEmail,
  useVerifyMfa,
} from '@/features/auth/queries';
import { needsMfa, type SessionUser } from '@/features/auth/types';
import { safeNext } from '@/features/auth/safeNext';
import { useFragmentToken } from '@/features/auth/useFragmentToken';
import { usePageTitle } from '@/lib/usePageTitle';

/**
 * Sign-in, registration, password reset and email confirmation. Quiet shopping-page styling: a
 * narrow form on white beside an off-white brand panel with the block grid (hidden on phones).
 */
function AuthShell({ title, intro, children }: { title: string; intro?: string; children: ReactNode }) {
  const { t } = useTranslation();
  usePageTitle(title);
  return (
    <div className="mx-auto grid max-w-[90rem] lg:min-h-[640px] lg:grid-cols-2">
      <div className="flex justify-center px-4 py-10 sm:px-8 lg:py-16">
        <div className="w-full max-w-md">
          <h1 className="text-3xl sm:text-4xl">{title}</h1>
          {intro && <p className="mt-3 text-steel">{intro}</p>}
          <div className="mt-8">{children}</div>
        </div>
      </div>
      <aside aria-hidden="true" className="relative hidden overflow-hidden bg-offwhite lg:block">
        <div className="absolute inset-0 grid grid-cols-6 gap-px p-px opacity-70">
          {Array.from({ length: 48 }, (_, i) => (
            <span key={i} className={i === 21 ? 'bg-curb' : i % 7 === 3 ? 'bg-line' : 'bg-paper'} />
          ))}
        </div>
        <div className="absolute bottom-12 left-12 right-12 bg-paper p-8">
          <p className="font-wide text-5xl uppercase leading-none">{t('auth.panelTitle')}</p>
          <p className="mt-4 max-w-sm text-steel">{t('auth.panelBody')}</p>
        </div>
      </aside>
    </div>
  );
}

function FormAlert({ message }: { message: string | null }) {
  if (!message) return null;
  return (
    <p role="alert" className="mb-6 flex items-start gap-2 rounded-control border border-brick bg-paper p-3 text-sm font-medium text-brick">
      <CircleAlert className="mt-0.5 size-4 shrink-0" aria-hidden="true" />
      {message}
    </p>
  );
}

function SentNotice({ title, body, children }: { title: string; body: string; children?: ReactNode }) {
  return (
    <div role="status" className="rounded-card border border-line p-6">
      <MailCheck className="size-8 text-moss" aria-hidden="true" />
      <h2 className="mt-4 text-xl font-bold">{title}</h2>
      <p className="mt-2 text-steel">{body}</p>
      {children && <div className="mt-6 flex flex-wrap gap-3">{children}</div>}
    </div>
  );
}

function useEmailSchema() {
  const { t } = useTranslation();
  return z.string().trim().min(1, t('auth.required')).max(254).email(t('auth.emailInvalid'));
}

function usePasswordSchema() {
  const { t } = useTranslation();
  return z.string().min(12, t('auth.password.tooShort')).max(64, t('auth.password.tooLong'));
}

/** Where a staff member goes after the password: the code step, then {@code next}. */
function twoStepUrl(next: string) {
  return `/sign-in/two-step?next=${encodeURIComponent(next)}`;
}

// ------------------------------------------------------------------ sign in

export function SignInPage() {
  const { t } = useTranslation();
  const [params] = useSearchParams();
  const navigate = useNavigate();
  const session = useSession();
  const login = useLogin();
  const [formError, setFormError] = useState<string | null>(null);
  const next = safeNext(params.get('next'));
  const schema = z.object({
    email: useEmailSchema(),
    password: z.string().min(1, t('auth.required')).max(200),
    rememberMe: z.boolean(),
  });
  type Values = z.infer<typeof schema>;
  const { register, handleSubmit, formState } = useForm<Values>({
    resolver: zodResolver(schema),
    defaultValues: { email: '', password: '', rememberMe: false },
  });

  if (session.data?.authenticated && !login.isSuccess) {
    return <Navigate to={needsMfa(session.data.user) ? twoStepUrl(next) : next} replace />;
  }

  const onSubmit = handleSubmit(async (values) => {
    setFormError(null);
    try {
      const signedIn = await login.mutateAsync(values);
      void navigate(needsMfa(signedIn.user) ? twoStepUrl(next) : next, { replace: true });
    } catch (error) {
      setFormError(errorMessage(t, error));
    }
  });

  return (
    <AuthShell title={t('auth.signIn.title')} intro={t('auth.signIn.intro')}>
      <FormAlert message={formError} />
      <form noValidate onSubmit={onSubmit} className="flex flex-col gap-5">
        <TextField label={t('auth.email')} type="email" autoComplete="email" required
          error={formState.errors.email?.message} {...register('email')} />
        <PasswordField label={t('auth.signIn.password')} autoComplete="current-password" required
          showLabel={t('auth.password.show')} hideLabel={t('auth.password.hide')}
          error={formState.errors.password?.message} {...register('password')} />
        <div>
          <Checkbox label={t('auth.signIn.rememberMe')} aria-describedby="remember-hint" {...register('rememberMe')} />
          <p id="remember-hint" className="ml-7.5 text-sm text-steel">{t('auth.signIn.rememberHint')}</p>
        </div>
        <Button type="submit" size="lg" fullWidth loading={login.isPending}>{t('auth.signIn.submit')}</Button>
      </form>
      <p className="mt-5">
        <Link to="/forgot-password" className="text-sm font-semibold underline underline-offset-4">{t('auth.signIn.forgot')}</Link>
      </p>
      <div className="mt-10 border-t border-line pt-6">
        <p className="text-steel">{t('auth.signIn.noAccount')}</p>
        <Link to={params.get('next') ? `/register?next=${encodeURIComponent(next)}` : '/register'}
          className={buttonClasses('secondary', 'md', true) + ' mt-3'}>
          {t('auth.signIn.createAccount')}
        </Link>
      </div>
    </AuthShell>
  );
}

// ------------------------------------------------------------------ two-step sign-in (staff)

export function TwoStepPage() {
  const { t } = useTranslation();
  const [params] = useSearchParams();
  const session = useSession();
  const next = safeNext(params.get('next'));

  if (session.isPending) {
    return (
      <AuthShell title={t('auth.twoStep.title')}>
        <Skeleton className="h-40 w-full" />
      </AuthShell>
    );
  }
  if (!session.data?.authenticated || !session.data.user) {
    return <Navigate to={`/sign-in?next=${encodeURIComponent(next)}`} replace />;
  }
  return <TwoStep user={session.data.user} next={next} />;
}

function TwoStep({ user, next }: { user: SessionUser; next: string }) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const logout = useLogout();
  // The state on arrival decides the screen: after set-up the session is already verified, but the
  // recovery codes must still be shown.
  const [arrival] = useState(user.mfa);
  const finish = () => void navigate(next, { replace: true });

  if (arrival === 'NOT_REQUIRED' || arrival === 'VERIFIED') return <Navigate to={next} replace />;

  const signOut = (
    <div className="mt-10 border-t border-line pt-6">
      <Button variant="ghost" loading={logout.isPending}
        onClick={() => logout.mutate(undefined, { onSuccess: () => void navigate('/', { replace: true }) })}>
        {t('auth.twoStep.signOutInstead')}
      </Button>
    </div>
  );

  if (arrival === 'SETUP_REQUIRED') {
    return (
      <AuthShell title={t('auth.twoStep.setupTitle')} intro={t('auth.twoStep.setupIntro')}>
        <MfaSetupFlow onDone={finish} doneLabel={t('auth.twoStep.continue')} />
        {signOut}
      </AuthShell>
    );
  }
  return (
    <AuthShell title={t('auth.twoStep.title')} intro={t('auth.twoStep.intro')}>
      <VerifyCodeForm onVerified={finish} />
      {signOut}
    </AuthShell>
  );
}

function VerifyCodeForm({ onVerified }: { onVerified: () => void }) {
  const { t } = useTranslation();
  const verify = useVerifyMfa();
  const [useRecovery, setUseRecovery] = useState(false);
  const [formError, setFormError] = useState<string | null>(null);
  const codeSchema = useCodeSchema();
  const schema = useRecovery
    ? z.object({ code: z.string(), recoveryCode: z.string().trim().min(1, t('auth.required')).max(20) })
    : z.object({ code: codeSchema, recoveryCode: z.string() });
  type Values = { code: string; recoveryCode: string };
  const { register, handleSubmit, formState, setError, clearErrors } = useForm<Values>({
    resolver: zodResolver(schema as z.ZodType<Values, Values>),
    defaultValues: { code: '', recoveryCode: '' },
  });

  const onSubmit = handleSubmit(async ({ code, recoveryCode }) => {
    setFormError(null);
    try {
      await verify.mutateAsync(useRecovery ? { recoveryCode } : { code });
      onVerified();
    } catch (error) {
      setFormError(applyServerErrors(t, error, setError, ['code', 'recoveryCode']));
    }
  });

  return (
    <>
      <FormAlert message={formError} />
      <form noValidate onSubmit={onSubmit} className="flex flex-col gap-5">
        {useRecovery ? (
          <TextField key="recovery" label={t('auth.twoStep.recoveryLabel')} hint={t('auth.twoStep.recoveryHint')}
            autoComplete="off" spellCheck={false} required
            error={formState.errors.recoveryCode?.message} {...register('recoveryCode')} />
        ) : (
          <TextField key="code" label={t('auth.twoStep.codeLabel')} hint={t('auth.twoStep.codeHint')} required
            {...CODE_INPUT} error={formState.errors.code?.message} {...register('code')} />
        )}
        <Button type="submit" size="lg" fullWidth loading={verify.isPending}>{t('auth.twoStep.submit')}</Button>
      </form>
      <p className="mt-5">
        <button type="button" className="text-sm font-semibold underline underline-offset-4"
          onClick={() => {
            setUseRecovery((v) => !v);
            setFormError(null);
            clearErrors();
          }}>
          {useRecovery ? t('auth.twoStep.useApp') : t('auth.twoStep.useRecovery')}
        </button>
      </p>
    </>
  );
}

// ------------------------------------------------------------------ register

export function RegisterPage() {
  const { t } = useTranslation();
  const [params] = useSearchParams();
  const session = useSession();
  const registerAccount = useRegister();
  const [formError, setFormError] = useState<string | null>(null);
  const [sentTo, setSentTo] = useState<string | null>(null);
  const schema = z.object({
    firstName: z.string().trim().min(1, t('auth.required')).max(60),
    lastName: z.string().trim().min(1, t('auth.required')).max(60),
    email: useEmailSchema(),
    password: usePasswordSchema(),
    marketingOptIn: z.boolean(),
  });
  type Values = z.infer<typeof schema>;
  const { register, handleSubmit, formState, setError } = useForm<Values>({
    resolver: zodResolver(schema),
    // Never pre-ticked (D101).
    defaultValues: { firstName: '', lastName: '', email: '', password: '', marketingOptIn: false },
  });

  if (session.data?.authenticated) return <Navigate to="/account" replace />;

  const onSubmit = handleSubmit(async (values) => {
    setFormError(null);
    try {
      await registerAccount.mutateAsync(values);
      setSentTo(values.email);
    } catch (error) {
      setFormError(applyServerErrors(t, error, setError, ['firstName', 'lastName', 'email', 'password']));
    }
  });

  if (sentTo) {
    const signInTo = params.get('next') ? `/sign-in?next=${encodeURIComponent(safeNext(params.get('next')))}` : '/sign-in';
    return (
      <AuthShell title={t('auth.register.title')}>
        <SentNotice title={t('auth.register.checkTitle')} body={t('auth.register.checkBody', { email: sentTo })}>
          <p className="w-full text-sm text-steel">{t('auth.register.checkHint')}</p>
          <Link to={signInTo} className={buttonClasses('primary')}>{t('auth.signIn.submit')}</Link>
        </SentNotice>
      </AuthShell>
    );
  }

  return (
    <AuthShell title={t('auth.register.title')} intro={t('auth.register.intro')}>
      <FormAlert message={formError} />
      <form noValidate onSubmit={onSubmit} className="flex flex-col gap-5">
        <div className="grid gap-5 sm:grid-cols-2">
          <TextField label={t('auth.register.firstName')} autoComplete="given-name" required
            error={formState.errors.firstName?.message} {...register('firstName')} />
          <TextField label={t('auth.register.lastName')} autoComplete="family-name" required
            error={formState.errors.lastName?.message} {...register('lastName')} />
        </div>
        <TextField label={t('auth.email')} type="email" autoComplete="email" required
          error={formState.errors.email?.message} {...register('email')} />
        <PasswordField label={t('auth.register.password')} autoComplete="new-password" required
          hint={t('auth.register.passwordHint')}
          showLabel={t('auth.password.show')} hideLabel={t('auth.password.hide')}
          error={formState.errors.password?.message} {...register('password')} />
        <div className="grid gap-1">
          <Checkbox label={t('marketing.optInLabel')} aria-describedby="register-optin-hint" {...register('marketingOptIn')} />
          <p id="register-optin-hint" className="pl-8 text-sm text-steel">{t('marketing.optInHint')}</p>
        </div>
        <Button type="submit" size="lg" fullWidth loading={registerAccount.isPending}>{t('auth.register.submit')}</Button>
      </form>
      <p className="mt-8 text-steel">
        {t('auth.register.haveAccount')}{' '}
        <Link to="/sign-in" className="font-semibold text-ink underline underline-offset-4">{t('auth.signInLink')}</Link>
      </p>
    </AuthShell>
  );
}

// ------------------------------------------------------------------ forgot password

export function ForgotPasswordPage() {
  const { t } = useTranslation();
  const forgot = useForgotPassword();
  const [formError, setFormError] = useState<string | null>(null);
  const [sentTo, setSentTo] = useState<string | null>(null);
  const schema = z.object({ email: useEmailSchema() });
  type Values = z.infer<typeof schema>;
  const { register, handleSubmit, formState } = useForm<Values>({
    resolver: zodResolver(schema),
    defaultValues: { email: '' },
  });

  const onSubmit = handleSubmit(async ({ email }) => {
    setFormError(null);
    try {
      await forgot.mutateAsync(email);
      setSentTo(email);
    } catch (error) {
      setFormError(errorMessage(t, error));
    }
  });

  return (
    <AuthShell title={t('auth.forgot.title')} intro={sentTo ? undefined : t('auth.forgot.intro')}>
      {sentTo ? (
        <SentNotice title={t('auth.forgot.sentTitle')} body={t('auth.forgot.sentBody', { email: sentTo })}>
          <Link to="/sign-in" className={buttonClasses('secondary')}>{t('auth.backToSignIn')}</Link>
        </SentNotice>
      ) : (
        <>
          <FormAlert message={formError} />
          <form noValidate onSubmit={onSubmit} className="flex flex-col gap-5">
            <TextField label={t('auth.email')} type="email" autoComplete="email" required
              error={formState.errors.email?.message} {...register('email')} />
            <Button type="submit" size="lg" fullWidth loading={forgot.isPending}>{t('auth.forgot.submit')}</Button>
          </form>
          <p className="mt-6">
            <Link to="/sign-in" className="text-sm font-semibold underline underline-offset-4">{t('auth.backToSignIn')}</Link>
          </p>
        </>
      )}
    </AuthShell>
  );
}

// ------------------------------------------------------------------ reset password

export function ResetPasswordPage() {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const token = useFragmentToken();
  const reset = useResetPassword();
  const [formError, setFormError] = useState<string | null>(null);
  const schema = z
    .object({ password: usePasswordSchema(), confirm: z.string() })
    .refine((v) => v.password === v.confirm, { path: ['confirm'], message: t('auth.reset.mismatch') });
  type Values = z.infer<typeof schema>;
  const { register, handleSubmit, formState, setError } = useForm<Values>({
    resolver: zodResolver(schema),
    defaultValues: { password: '', confirm: '' },
  });

  if (!token) {
    return (
      <AuthShell title={t('auth.reset.missingTitle')} intro={t('auth.reset.missingBody')}>
        <Link to="/forgot-password" className={buttonClasses('primary')}>{t('auth.reset.requestNew')}</Link>
      </AuthShell>
    );
  }

  const onSubmit = handleSubmit(async ({ password }) => {
    setFormError(null);
    try {
      await reset.mutateAsync({ token, password });
      toast.success(t('auth.reset.done'));
      void navigate('/sign-in', { replace: true });
    } catch (error) {
      setFormError(applyServerErrors(t, error, setError, ['password']));
    }
  });

  const expired = formError === t('auth.errors.tokenInvalid');
  return (
    <AuthShell title={t('auth.reset.title')} intro={t('auth.reset.intro')}>
      <FormAlert message={formError} />
      {expired ? (
        <Link to="/forgot-password" className={buttonClasses('primary')}>{t('auth.reset.requestNew')}</Link>
      ) : (
        <form noValidate onSubmit={onSubmit} className="flex flex-col gap-5">
          <PasswordField label={t('auth.reset.password')} autoComplete="new-password" required
            hint={t('auth.register.passwordHint')}
            showLabel={t('auth.password.show')} hideLabel={t('auth.password.hide')}
            error={formState.errors.password?.message} {...register('password')} />
          <PasswordField label={t('auth.reset.confirm')} autoComplete="new-password" required
            showLabel={t('auth.password.show')} hideLabel={t('auth.password.hide')}
            error={formState.errors.confirm?.message} {...register('confirm')} />
          <Button type="submit" size="lg" fullWidth loading={reset.isPending}>{t('auth.reset.submit')}</Button>
        </form>
      )}
    </AuthShell>
  );
}

// ------------------------------------------------------------------ accept a staff invitation

export function AcceptInvitationPage() {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const token = useFragmentToken();
  const accept = useAcceptInvitation();
  const [formError, setFormError] = useState<string | null>(null);
  const schema = z
    .object({ password: usePasswordSchema(), confirm: z.string() })
    .refine((v) => v.password === v.confirm, { path: ['confirm'], message: t('auth.reset.mismatch') });
  type Values = z.infer<typeof schema>;
  const { register, handleSubmit, formState, setError } = useForm<Values>({
    resolver: zodResolver(schema),
    defaultValues: { password: '', confirm: '' },
  });

  if (!token) {
    return (
      <AuthShell title={t('auth.invite.missingTitle')} intro={t('auth.invite.missingBody')}>
        <Link to="/sign-in" className={buttonClasses('secondary')}>{t('auth.signInLink')}</Link>
      </AuthShell>
    );
  }

  const onSubmit = handleSubmit(async ({ password }) => {
    setFormError(null);
    try {
      await accept.mutateAsync({ token, password });
      toast.success(t('auth.invite.done'));
      void navigate('/sign-in?next=%2Fadmin', { replace: true });
    } catch (error) {
      setFormError(applyServerErrors(t, error, setError, ['password']));
    }
  });

  const expired = formError === t('auth.errors.tokenInvalid');
  return (
    <AuthShell title={t('auth.invite.title')} intro={t('auth.invite.intro')}>
      <FormAlert message={expired ? t('auth.invite.expired') : formError} />
      {!expired && (
        <form noValidate onSubmit={onSubmit} className="flex flex-col gap-5">
          <PasswordField label={t('auth.invite.password')} autoComplete="new-password" required
            hint={t('auth.register.passwordHint')}
            showLabel={t('auth.password.show')} hideLabel={t('auth.password.hide')}
            error={formState.errors.password?.message} {...register('password')} />
          <PasswordField label={t('auth.reset.confirm')} autoComplete="new-password" required
            showLabel={t('auth.password.show')} hideLabel={t('auth.password.hide')}
            error={formState.errors.confirm?.message} {...register('confirm')} />
          <Button type="submit" size="lg" fullWidth loading={accept.isPending}>{t('auth.invite.submit')}</Button>
        </form>
      )}
    </AuthShell>
  );
}

// ------------------------------------------------------------------ confirm a new email address

export function ConfirmEmailPage() {
  const { t } = useTranslation();
  const token = useFragmentToken();
  const confirm = useConfirmEmailChange(token);

  useEffect(() => {
    if (confirm.isSuccess) toast.success(t('auth.confirmEmail.successTitle'));
  }, [confirm.isSuccess, t]);

  if (!token) {
    return (
      <AuthShell title={t('auth.reset.missingTitle')} intro={t('auth.reset.missingBody')}>
        <Link to="/account" className={buttonClasses('primary')}>{t('auth.verify.goToAccount')}</Link>
      </AuthShell>
    );
  }
  if (confirm.isPending) {
    return (
      <AuthShell title={t('auth.confirmEmail.title')}>
        <div aria-busy="true">
          <p className="text-steel">{t('auth.confirmEmail.checking')}</p>
          <Skeleton className="mt-6 h-11 w-48" />
        </div>
      </AuthShell>
    );
  }
  if (confirm.isError) {
    return (
      <AuthShell title={t('auth.confirmEmail.failedTitle')}>
        <FormAlert message={errorMessage(t, confirm.error)} />
        <Link to="/account" className={buttonClasses('primary')}>{t('auth.verify.goToAccount')}</Link>
      </AuthShell>
    );
  }
  const signedIn = confirm.data.authenticated;
  return (
    <AuthShell title={t('auth.confirmEmail.successTitle')} intro={t('auth.confirmEmail.successBody')}>
      <Link to={signedIn ? '/account' : '/sign-in?next=%2Faccount'} className={buttonClasses('primary')}>
        {signedIn ? t('auth.verify.goToAccount') : t('auth.signInLink')}
      </Link>
    </AuthShell>
  );
}

// ------------------------------------------------------------------ verify email

export function VerifyEmailPage() {
  const { t } = useTranslation();
  const token = useFragmentToken();
  const verify = useVerifyEmail(token);
  const session = useSession();

  useEffect(() => {
    if (verify.isSuccess) toast.success(t('auth.verify.successTitle'));
  }, [verify.isSuccess, t]);

  if (!token) {
    return (
      <AuthShell title={t('auth.reset.missingTitle')} intro={t('auth.reset.missingBody')}>
        <Link to="/account" className={buttonClasses('primary')}>{t('auth.verify.goToAccount')}</Link>
      </AuthShell>
    );
  }
  if (verify.isPending) {
    return (
      <AuthShell title={t('auth.verify.title')}>
        <div aria-busy="true">
          <p className="text-steel">{t('auth.verify.checking')}</p>
          <Skeleton className="mt-6 h-11 w-48" />
        </div>
      </AuthShell>
    );
  }
  const signedIn = verify.data?.authenticated ?? session.data?.authenticated ?? false;
  if (verify.isError) {
    return (
      <AuthShell title={t('auth.verify.failedTitle')}>
        <FormAlert message={errorMessage(t, verify.error)} />
        <Link to={signedIn ? '/account' : '/sign-in?next=%2Faccount'} className={buttonClasses('primary')}>
          {signedIn ? t('auth.verify.goToAccount') : t('auth.signInLink')}
        </Link>
      </AuthShell>
    );
  }
  return (
    <AuthShell title={t('auth.verify.successTitle')} intro={t('auth.verify.successBody')}>
      <Link to={signedIn ? '/account' : '/sign-in?next=%2Faccount'} className={buttonClasses('primary')}>
        {signedIn ? t('auth.verify.goToAccount') : t('auth.signInLink')}
      </Link>
    </AuthShell>
  );
}
