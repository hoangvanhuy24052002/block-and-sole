import i18n from 'i18next';
import { initReactI18next } from 'react-i18next';
import en from './en.json';

/**
 * English first. Every UI string lives in a locale file; French (fr.json) is added in Phase 16.
 * Strings that come from the API (store name, announcement) are managed in admin instead.
 */
export const resources = { en: { translation: en } } as const;

void i18n.use(initReactI18next).init({
  resources,
  lng: 'en',
  fallbackLng: 'en',
  supportedLngs: ['en'],
  interpolation: { escapeValue: false }, // React already escapes output
  returnNull: false,
});

export default i18n;
