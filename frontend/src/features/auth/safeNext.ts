/**
 * Where to go after signing in. Only paths on this site are allowed, so a crafted
 * `?next=https://evil.example` link cannot send someone elsewhere.
 */
export function safeNext(next: string | null | undefined, fallback = '/account'): string {
  if (!next || !next.startsWith('/') || next.startsWith('//') || next.startsWith('/\\')) return fallback;
  if (/^\/(sign-in|register|forgot-password|reset-password)\b/.test(next)) return fallback;
  return next;
}

/** Reads `token` from the URL fragment (`#token=...`). Pure, so it is safe in a state initialiser. */
export function readFragmentToken(): string | null {
  const match = /(?:^#|&)token=([A-Za-z0-9_-]{20,100})/.exec(window.location.hash);
  return match?.[1] ?? null;
}

/** Removes the fragment from the address bar so the token does not stay in history. */
export function clearFragment() {
  if (window.location.hash) {
    window.history.replaceState(window.history.state, '', window.location.pathname + window.location.search);
  }
}
