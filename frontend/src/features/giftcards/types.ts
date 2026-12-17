/** Shapes of the e-gift card API (backend: giftcard.GiftCardApi). Codes are only ever sent, never returned. */
export interface GiftCardOptions {
  presets: number[];
  min: number;
  max: number;
  paymentsAvailable: boolean;
}

export interface PurchaseRequest {
  amount: number;
  recipientName: string;
  recipientEmail: string;
  senderName: string;
  message?: string;
  buyerEmail: string;
}

export interface PurchaseStart {
  purchaseNumber: string;
  clientSecret: string;
  publishableKey: string;
  amount: number;
  currency: string;
}

export interface PurchaseView {
  purchaseNumber: string;
  status: 'AWAITING_PAYMENT' | 'PAID';
  paymentStatus: 'PENDING' | 'FAILED' | 'PAID';
  amount: number;
  currency: string;
  recipientName: string;
  /** Masked: j•••@example.com. */
  recipientEmail: string;
  paidAt?: string;
}

export interface BalanceView {
  last4: string;
  balance: number;
  currency: string;
  status: 'ACTIVE' | 'DISABLED';
}
