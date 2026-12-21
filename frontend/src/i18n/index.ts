import i18n from 'i18next';
import { initReactI18next } from 'react-i18next';
import { lang } from '@/lib/locale';
import en from './en.json';

/**
 * Every UI string lives in a locale file: English (en.json) and Canadian French (fr.json, D110, D111).
 * The language comes from the address (/fr/…) and is fixed for the page load. Admin strings (admin.en.json)
 * are English only and merged into both languages when the admin chunk loads.
 */
export const resources = { en: { translation: en } } as const;

const init = i18n.use(initReactI18next).init({
  resources,
  lng: 'en',
  fallbackLng: 'en',
  supportedLngs: ['en', 'fr'],
  interpolation: { escapeValue: false }, // React already escapes output
  returnNull: false,
});

/**
 * Resolves once the page's strings are loaded. French is a separate chunk, fetched only on /fr/ pages so English
 * visitors never download it; main.tsx waits for this before the first render.
 */
export const i18nReady: Promise<unknown> = lang() === 'fr'
  ? Promise.all([init, import('./fr.json')]).then(([, fr]) => {
    i18n.addResourceBundle('fr', 'translation', fr.default, true, true);
    return i18n.changeLanguage('fr');
  })
  : init;

if (typeof document !== 'undefined') document.documentElement.lang = lang() === 'fr' ? 'fr-CA' : 'en-CA';

export default i18n;
