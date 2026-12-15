/** Multi-value filter keys, stored comma-separated in the URL. */
export const MULTI_KEYS = ['brand', 'gender', 'size', 'width', 'colour', 'material', 'activity'] as const;
export type MultiKey = (typeof MULTI_KEYS)[number];

export function readMulti(params: URLSearchParams, key: string): string[] {
  return (params.get(key) ?? '').split(',').map((v) => v.trim()).filter(Boolean);
}
