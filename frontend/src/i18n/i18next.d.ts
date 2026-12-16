import 'i18next';
import type admin from './admin.en.json';
import type en from './en.json';

declare module 'i18next' {
  interface CustomTypeOptions {
    defaultNS: 'translation';
    // Admin strings load with the admin chunk (i18n/admin.ts), not with the storefront.
    resources: { translation: typeof en & { admin: typeof admin } };
  }
}
