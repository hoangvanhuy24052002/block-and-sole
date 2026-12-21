/**
 * The page's language (D110). French pages live under /fr/; the language is fixed when the page loads and
 * switching is a full page load to the same address in the other language, so the whole app reads it once.
 */
export type Lang = 'en' | 'fr';

function detect(): Lang {
  if (typeof window === 'undefined') return 'en';
  return /^\/fr(\/|$)/.test(window.location.pathname) ? 'fr' : 'en';
}

let current: Lang = detect();

export function lang(): Lang {
  return current;
}

/** Tests only: render as if the page were opened in this language. */
export function setLangForTests(next: Lang) {
  current = next;
}

/** Locale for Intl formats: "1 234,50 $" and "20 déc. 2026" in French. */
export function intlLocale(): 'en-CA' | 'fr-CA' {
  return current === 'fr' ? 'fr-CA' : 'en-CA';
}

/** The router's base path: French pages are the same routes under /fr. */
export function routerBasename(): string | undefined {
  return current === 'fr' ? '/fr' : undefined;
}

/**
 * The address of the current page in the other language: /fr/products/x ↔ /products/x. Takes the router's
 * location (without the /fr base). Query and hash are kept, so filters and sort survive the switch.
 */
export function otherLanguageHref(location: { pathname: string; search: string; hash: string }): string {
  return `${pathIn(current === 'fr' ? 'en' : 'fr', location.pathname)}${location.search}${location.hash}`;
}

/** A site path in a given language, for links that leave the router (emails, switch). */
export function pathIn(target: Lang, path: string): string {
  if (target === 'en') return path;
  return path === '/' ? '/fr' : `/fr${path}`;
}
