import type { FieldValues, Path, UseFormSetError } from 'react-hook-form';
import type { TFunction } from 'i18next';
import { ApiError } from '@/lib/api';

/** Error codes with their own wording; anything else falls back to the server's message. */
const CODE_KEYS: Record<string, string> = {
  INVALID_CREDENTIALS: 'auth.errors.invalidCredentials',
  RATE_LIMITED: 'auth.errors.rateLimited',
  TOKEN_INVALID: 'auth.errors.tokenInvalid',
  ACCOUNT_DISABLED: 'auth.errors.accountDisabled',
  NETWORK_ERROR: 'errors.network',
  CSRF_INVALID: 'auth.errors.sessionExpired',
  ACCOUNT_DELETE_BLOCKED: 'account.privacy.blocked',
};

const FIELD_CODE_KEYS: Record<string, string> = {
  TooShort: 'auth.password.tooShort',
  TooLong: 'auth.password.tooLong',
  Common: 'auth.password.common',
  TooSimple: 'auth.password.tooSimple',
  ContainsEmail: 'auth.password.containsEmail',
  Incorrect: 'account.security.currentIncorrect',
  Unchanged: 'account.security.unchanged',
  PostalCode: 'account.addresses.postalCodeInvalid',
};

/** Wording that depends on the field as well as the code. */
const FIELD_SPECIFIC_KEYS: Record<string, string> = {
  'code.Incorrect': 'auth.twoStep.codeIncorrect',
  'recoveryCode.Incorrect': 'auth.twoStep.recoveryIncorrect',
  'newEmail.Unchanged': 'account.email.unchanged',
  'password.Incorrect': 'account.privacy.passwordIncorrect',
  'confirm.Mismatch': 'account.privacy.typeDelete',
};

export function errorMessage(t: TFunction, error: unknown): string {
  if (error instanceof ApiError) {
    const key = CODE_KEYS[error.code];
    if (key) return t(key as never);
    if (error.status >= 500) return t('errors.loadFailed');
    return error.message;
  }
  return t('errors.loadFailed');
}

/**
 * Puts server field errors on the matching form fields. Returns the message for the whole form,
 * or `null` when every problem was attached to a field.
 */
export function applyServerErrors<T extends FieldValues>(
  t: TFunction,
  error: unknown,
  setError: UseFormSetError<T>,
  fields: ReadonlyArray<Path<T>>,
): string | null {
  if (error instanceof ApiError && error.code === 'VALIDATION_FAILED' && error.fieldErrors.length > 0) {
    let unmatched = false;
    for (const fieldError of error.fieldErrors) {
      const field = fields.find((f) => f === fieldError.field);
      const key = FIELD_SPECIFIC_KEYS[`${fieldError.field}.${fieldError.code}`] ?? FIELD_CODE_KEYS[fieldError.code];
      const message = key ? t(key as never) : fieldError.message;
      if (field) setError(field, { type: 'server', message }, { shouldFocus: true });
      else unmatched = true;
    }
    return unmatched ? error.message : null;
  }
  return errorMessage(t, error);
}
