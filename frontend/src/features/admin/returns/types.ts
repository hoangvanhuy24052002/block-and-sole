/** Returns for staff (backend: returns.ReturnApi, staff part). Amounts and permissions are the server's. */
import type { ItemCondition, ReturnMethod, ReturnReason, ReturnStatus, ReturnType } from '@/features/returns/types';

export type { ItemCondition, ReturnMethod, ReturnReason, ReturnStatus, ReturnType };

export interface ReturnRow {
  returnNumber: string;
  orderNumber: string;
  type: ReturnType;
  method: ReturnMethod;
  status: ReturnStatus;
  reason: ReturnReason;
  customerName: string;
  email: string;
  guest: boolean;
  units: number;
  refundAmount?: number;
  createdAt: string;
}

export interface ReturnCounts {
  requested: number;
  approved: number;
  received: number;
  completed: number;
  rejected: number;
}

export interface AdminReturnItem {
  id: number;
  orderItemId: number;
  sku: string;
  name: string;
  brand: string;
  colourway: string;
  size: string;
  quantity: number;
  exchangeSku?: string;
  exchangeSize?: string;
  condition?: ItemCondition;
  inspectionNote?: string;
  maxRefund: number;
  suggestedRefund: number;
  refundAmount?: number;
  refundNote?: string;
}

export interface ReturnEventRow {
  fromStatus?: ReturnStatus;
  toStatus: ReturnStatus;
  note?: string;
  by?: string;
  at: string;
}

export interface ReturnActions {
  approve: boolean;
  reject: boolean;
  receive: boolean;
  refund: boolean;
}

export interface ReturnLocation {
  id: number;
  name: string;
  type: string;
}

export interface AdminReturn {
  returnNumber: string;
  orderNumber: string;
  type: ReturnType;
  method: ReturnMethod;
  reason: ReturnReason;
  comment?: string;
  status: ReturnStatus;
  decisionNote?: string;
  customerName: string;
  email: string;
  guest: boolean;
  items: AdminReturnItem[];
  deliveryRefund: number;
  orderRefundable: number;
  refundAmount?: number;
  deliveryRefunded: boolean;
  replacementOrderNumber?: string;
  replacementStatus?: string;
  receivedAt?: ReturnLocation;
  assignedStore?: ReturnLocation;
  locations: ReturnLocation[];
  createdAt: string;
  history: ReturnEventRow[];
  actions: ReturnActions;
}

export interface Inspection {
  returnItemId: number;
  condition: ItemCondition;
  note?: string;
}

export interface ItemRefund {
  returnItemId: number;
  amount: number;
  note?: string;
}

export interface ReturnFilters {
  q: string;
  status: string;
  page: number;
}
