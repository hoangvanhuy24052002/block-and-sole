/** Shapes of the auth API (backend: auth.AuthApi). */

/**
 * Two-step sign-in for staff. SETUP_REQUIRED and CODE_REQUIRED mean the staff permissions are held back
 * until the step is done (D31).
 */
export type MfaState = 'NOT_REQUIRED' | 'SETUP_REQUIRED' | 'CODE_REQUIRED' | 'VERIFIED';

export interface SessionUser {
  id: number;
  email: string;
  firstName: string;
  lastName: string;
  emailVerified: boolean;
  permissions: string[];
  mfa: MfaState;
}

export interface SessionView {
  authenticated: boolean;
  user?: SessionUser;
}

export interface MfaSetup {
  /** Base32 key, for typing into the app by hand. */
  key: string;
  /** otpauth:// URI, shown as a QR code. */
  uri: string;
}

export interface RecoveryCodesResult {
  codes: string[];
  session: SessionView;
}

export interface MfaStatus {
  mfa: MfaState;
  enrolled: boolean;
  recoveryCodesLeft: number;
}

/** True while a staff member still has to set up or enter a code. */
export function needsMfa(user: SessionUser | undefined): boolean {
  return user?.mfa === 'SETUP_REQUIRED' || user?.mfa === 'CODE_REQUIRED';
}
