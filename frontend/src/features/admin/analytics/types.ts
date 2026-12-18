/** Shapes of the dashboard and report API (backend: analytics.AnalyticsApi, D72). */
export interface Range {
  from: string;
  to: string;
  previousFrom: string;
  previousTo: string;
  timeZone: string;
}

export type KpiKind = 'MONEY' | 'COUNT';

export type KpiKey = 'netSales' | 'orders' | 'averageOrder' | 'units' | 'newCustomers'
  | 'toFulfil' | 'pickupsWaiting' | 'returnsOpen' | 'lowStock' | 'outOfStock';

export interface Kpi {
  key: KpiKey;
  kind: KpiKind;
  /** Absent when it cannot be worked out (an average over no orders). */
  value?: number;
  /** The previous period's value; absent for figures about the store right now. */
  previous?: number;
}

export interface ChartPoint {
  start: string;
  netSales: number;
  orders: number;
}

export interface Dashboard {
  range: Range;
  sales: Kpi[];
  work: Kpi[];
  chart: { bucket: 'DAY' | 'WEEK' | 'MONTH'; points: ChartPoint[] };
  topProducts: { productId: number; name: string; brand: string; image?: string; units: number; sales: number }[];
  lowStock: { productId: number; name: string; brand: string; size: string; sku: string; available: number; image?: string }[];
  lowStockThreshold: number;
}

export type ColumnKind = 'TEXT' | 'DATE' | 'COUNT' | 'MONEY' | 'PERCENT' | 'DECIMAL';

export interface Column {
  key: string;
  label: string;
  kind: ColumnKind;
}

export type Cell = string | number | null | undefined;

export interface Report {
  key: string;
  title: string;
  range: Range;
  groupBy?: string;
  columns: Column[];
  rows: Record<string, Cell>[];
  totals?: Record<string, Cell>;
  notes: string[];
}

export interface ReportInfo {
  key: string;
  title: string;
  grouped: boolean;
}
