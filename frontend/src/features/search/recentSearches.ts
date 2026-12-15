import { useSyncExternalStore } from 'react';

/** The shopper's last searches, on this device only. */
const KEY = 'bs.recentSearches';
const MAX = 6;
const listeners = new Set<() => void>();

function read(): string[] {
  try {
    const parsed: unknown = JSON.parse(window.localStorage.getItem(KEY) ?? '[]');
    return Array.isArray(parsed) ? parsed.filter((s): s is string => typeof s === 'string' && s.length <= 100) : [];
  } catch {
    return [];
  }
}

let snapshot = typeof window === 'undefined' ? [] : read();

function write(next: string[]) {
  try {
    window.localStorage.setItem(KEY, JSON.stringify(next));
  } catch {
    // Storage blocked: recent searches stay empty.
  }
  snapshot = next;
  listeners.forEach((l) => l());
}

export function rememberSearch(query: string) {
  const q = query.trim().replace(/\s+/g, ' ').toLowerCase();
  if (q.length < 2) return;
  write([q, ...read().filter((s) => s !== q)].slice(0, MAX));
}

export function clearRecentSearches() {
  write([]);
}

export function useRecentSearches(): string[] {
  return useSyncExternalStore(
    (l) => {
      listeners.add(l);
      return () => listeners.delete(l);
    },
    () => snapshot,
    () => [],
  );
}
