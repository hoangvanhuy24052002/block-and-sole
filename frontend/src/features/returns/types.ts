/** Returns and exchanges for customers and guests (backend: returns.ReturnApi). Amounts come from the server. */

export const RETURN_STATUSES = ['REQUESTED', 'APPROVED', 'REJECTED', 'RECEIVED', 'COMPLETED'] as const;
export type ReturnStatus = (typeof RETURN_STATUSES)[number];
export type ReturnType = 'RETURN' | 'EXCHANGE';
export type ReturnMethod = 'MAIL' | 'STORE';
export const RETURN_REASONS = ['TOO_SMALL', 'TOO_BIG', 'CHANGED_MIND', 'NOT_AS_DESCRIBED', 'DAMAGED', 'WRONG_ITEM', 'OTHER'] as const;
export type ReturnReason = (typeof RETURN_REASONS)[number];
export type ItemCondition = 'SELLABLE' | 'NOT_SELLABLE' | 'REFUSED';

export interface SizeOption {
  sku: string;
  size: string;
  available: boolean;
}

export interface OptionItem {
  orderItemId: number;
  name: string;
  brand: string;
  colourway: string;
  size: string;
  quantity: number;
  returnable: number;
  paidPerUnit: number;
  exchangeSizes: SizeOption[];
}

export interface ReturnSummary {
  returnNumber: string;
  orderNumber: string;
  type: ReturnType;
  status: ReturnStatus;
  units: number;
  refundAmount?: number;
  createdAt: string;
}

export interface ReturnOptions {
  orderNumber: string;
  eligible: boolean;
  notEligibleReason?: string;
  deliveredAt?: string;
  deadline?: string;
  windowDays: number;
  items: OptionItem[];
  returns: ReturnSummary[];
}

export interface ReturnItemView {
  id: number;
  name: string;
  brand: string;
  colourway: string;
  size: string;
  quantity: number;
  exchangeSize?: string;
  condition?: ItemCondition;
  inspectionNote?: string;
  refundAmount?: number;
  refundNote?: string;
}

export interface ReturnEvent {
  status: ReturnStatus;
  note?: string;
  at: string;
}

export interface ReturnView {
  returnNumber: string;
  orderNumber: string;
  type: ReturnType;
  method: ReturnMethod;
  reason: ReturnReason;
  comment?: string;
  status: ReturnStatus;
  decisionNote?: string;
  items: ReturnItemView[];
  refundAmount?: number;
  deliveryRefunded: boolean;
  replacementOrderNumber?: string;
  returnAddress?: string;
  createdAt: string;
  history: ReturnEvent[];
}

export interface ReturnPage {
  items: ReturnSummary[];
  page: number;
  pageSize: number;
  total: number;
}

export interface NewReturnItem {
  orderItemId: number;
  quantity: number;
  exchangeSku?: string;
}

export interface NewReturn {
  type: ReturnType;
  method: ReturnMethod;
  reason: ReturnReason;
  comment?: string;
  items: NewReturnItem[];
}

export interface GuestLookup {
  orderNumber: string;
  email: string;
}
