import type { ImageView } from '@/features/catalog/types';

export type ReleaseStatus = 'UPCOMING' | 'AVAILABLE' | 'SOLD_OUT' | 'DELAYED' | 'CANCELLED';
export type ReleaseReason = 'NOT_OPEN' | 'DELAYED' | 'CANCELLED' | 'MEMBERS_ONLY' | 'OVER_LIMIT' | 'SOLD_OUT' | 'DRAW';
export type ReleaseMethod = 'FIRST_COME' | 'DRAW';
/** Where a draw is: entries not open, open, closed and drawing, results (holds and waitlist), closed. */
export type DrawPhase = 'NOT_OPEN' | 'OPEN' | 'DRAWING' | 'RESULTS' | 'CLOSED';
export type EntryStatus = 'ENTERED' | 'WON' | 'WAITLIST' | 'OFFERED' | 'PURCHASED' | 'EXPIRED' | 'NOT_SELECTED';

/** The customer's own draw entry. {@code payBy} while a pair is held; {@code waitlistPosition} while waiting. */
export interface DrawEntry {
  id: number;
  status: EntryStatus;
  sku: string;
  size: string;
  payBy?: string;
  waitlistPosition?: number;
}

export interface CalendarItem {
  slug: string;
  productName: string;
  brand: string;
  colourway: string;
  styleCode: string;
  image: ImageView;
  price: number;
  currency: string;
  releaseAt: string;
  status: ReleaseStatus;
  membersOnly: boolean;
  purchaseLimit: number;
  note?: string;
  method: ReleaseMethod;
  entryOpensAt?: string;
  drawPhase?: DrawPhase;
}

export interface CalendarPage {
  items: CalendarItem[];
  page: number;
  pageSize: number;
  total: number;
}

/** One colourway's release as this visitor sees it (Elite window, members only, limit, reminder). */
export interface ColourwayRelease {
  styleCode: string;
  status: ReleaseStatus;
  releaseAt: string;
  opensAt: string;
  earlyAccess: boolean;
  canBuy: boolean;
  reason?: ReleaseReason;
  membersOnly: boolean;
  purchaseLimit: number;
  bought: number;
  reminderSet: boolean;
  note?: string;
  method: ReleaseMethod;
  entryOpensAt?: string;
  drawPhase?: DrawPhase;
  entry?: DrawEntry;
}

export interface ProductReleaseView {
  releases: ColourwayRelease[];
  restockAlerts: string[];
  serverTime: string;
}

export interface Reminder {
  id: number;
  kind: 'RELEASE' | 'RESTOCK';
  slug?: string;
  productName: string;
  brand: string;
  colourway: string;
  styleCode: string;
  sku?: string;
  size?: string;
  image?: ImageView;
  releaseAt?: string;
  status?: ReleaseStatus;
  createdAt: string;
}
