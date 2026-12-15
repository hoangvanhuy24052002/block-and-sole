import { useTranslation } from 'react-i18next';
import { z } from 'zod';

/** Six digits; spaces typed or pasted from an app ("123 456") are ignored. */
export function useCodeSchema() {
  const { t } = useTranslation();
  return z
    .string()
    .transform((v) => v.replace(/\s/g, ''))
    .pipe(z.string().regex(/^\d{6}$/, t('auth.twoStep.codeFormat')));
}

/** The 6-digit code field: numeric keyboard on phones and one-time-code autofill. */
export const CODE_INPUT = {
  inputMode: 'numeric' as const,
  autoComplete: 'one-time-code',
  maxLength: 7,
  spellCheck: false,
};
