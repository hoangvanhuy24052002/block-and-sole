import { useSyncExternalStore } from 'react';

/** Recently viewed product slugs, newest first, kept on this device only. */
const KEY = 'bs.recentlyViewed';
const MAX = 12;
const listeners = new Set<() => void>();

function read(): string[] {
  try {
    const raw = window.localStorage.getItem(KEY);
    const parsed: unknown = raw ? JSON.parse(raw) : [];
    return Array.isArray(parsed) ? parsed.filter((s): s is string => typeof s === 'string' && /^[a-z0-9-]{1,160}$/.test(s)) : [];
  } catch {
    return [];
  }
}

let snapshot = typeof window === 'undefined' ? [] : read();

export function rememberProduct(slug: string) {
  const next = [slug, ...read().filter((s) => s !== slug)].slice(0, MAX);
  try {
    window.localStorage.setItem(KEY, JSON.stringify(next));
  } catch {
    // Storage full or blocked (private mode): the feature simply stays empty.
  }
  snapshot = next;
  listeners.forEach((l) => l());
}

export function useRecentlyViewed(): string[] {
  return useSyncExternalStore(
    (listener) => {
      listeners.add(listener);
      return () => listeners.delete(listener);
    },
    () => snapshot,
    () => [],
  );
}
