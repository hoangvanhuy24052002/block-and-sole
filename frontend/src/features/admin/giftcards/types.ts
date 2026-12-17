/** Shapes of the admin gift card API (backend: giftcard.GiftCardAdminApi). Staff never see a code. */
export type GiftCardStatus = 'ACTIVE' | 'DISABLED';
export type GiftCardSource = 'PURCHASE' | 'ADMIN' | 'REISSUE';
export type LedgerKind = 'ISSUE' | 'REDEEM' | 'RELEASE' | 'REFUND' | 'TRANSFER_OUT' | 'TRANSFER_IN';

export interface GiftCardRow {
  id: number;
  last4: string;
  status: GiftCardStatus;
  source: GiftCardSource;
  initialAmount: number;
  balance: number;
  recipientName?: string;
  recipientEmail?: string;
  purchaseNumber?: string;
  createdAt: string;
}

export interface GiftCardPage {
  items: GiftCardRow[];
  page: number;
  pageSize: number;
  total: number;
}

export interface LedgerEntry {
  id: number;
  kind: LedgerKind;
  amount: number;
  balanceAfter: number;
  orderNumber?: string;
  note?: string;
  by?: string;
  at: string;
}

export interface GiftCardDetail {
  id: number;
  last4: string;
  status: GiftCardStatus;
  statusReason?: string;
  source: GiftCardSource;
  initialAmount: number;
  balance: number;
  currency: string;
  recipientName?: string;
  recipientEmail?: string;
  senderName?: string;
  message?: string;
  purchaseNumber?: string;
  buyerEmail?: string;
  replacesId?: number;
  replacesLast4?: string;
  replacedById?: number;
  replacedByLast4?: string;
  createdBy?: string;
  createdAt: string;
  version: number;
  ledger: LedgerEntry[];
}

export interface GiftCardSummary {
  activeCards: number;
  outstanding: number;
}

export interface IssueInput {
  amount: number;
  recipientName: string;
  recipientEmail: string;
  message?: string;
  reason: string;
}

export type GiftCardAction =
  | { kind: 'disable'; reason: string; version: number }
  | { kind: 'enable'; version: number }
  | { kind: 'reissue'; reason: string; version: number; recipientName?: string; recipientEmail?: string };
