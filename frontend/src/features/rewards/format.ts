/** 12500 -> "12,500". */
export function formatPoints(points: number): string {
  return new Intl.NumberFormat('en-CA').format(points);
}
