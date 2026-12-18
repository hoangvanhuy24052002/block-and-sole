import type { ImageView } from '@/features/catalog/types';
import type { DrawPhase, ReleaseMethod, ReleaseStatus } from '@/features/releases/types';

export type ReleaseState = 'SCHEDULED' | 'DELAYED' | 'CANCELLED';
export type ReleaseView = 'upcoming' | 'live' | 'cancelled' | 'all';

export interface AdminRelease {
  id: number;
  productId: number;
  productName: string;
  productStatus: string;
  brand: string;
  colourway: string;
  styleCode: string;
  image?: ImageView;
  price: number;
  releaseAt: string;
  state: ReleaseState;
  status: ReleaseStatus;
  purchaseLimit: number;
  membersOnly: boolean;
  /** Elite early window for this release; absent = the store setting. */
  earlyMinutes?: number;
  effectiveEarlyMinutes: number;
  note?: string;
  reminders: number;
  pairsOrdered: number;
  /** Sales (or the Elite window) have started: the time can no longer change. */
  opened: boolean;
  version: number;
  method: ReleaseMethod;
  entryOpensAt?: string;
  drawPhase?: DrawPhase;
  drawnAt?: string;
  drawClosedAt?: string;
}

export interface DrawSize {
  sku: string;
  size: string;
  entries: number;
  won: number;
  offered: number;
  purchased: number;
  expired: number;
  waitlist: number;
  notSelected: number;
  available: number;
}

export type DrawEventKind = 'ENTERED' | 'CHANGED' | 'WITHDRAWN' | 'DRAWN' | 'WON' | 'WAITLISTED' | 'OFFERED'
  | 'PURCHASED' | 'EXPIRED' | 'NOT_SELECTED' | 'CLOSED';

export interface DrawEvent {
  id: number;
  event: DrawEventKind;
  entryId?: number;
  entrant?: string;
  detail?: string;
  actor?: string;
  at: string;
}

/** A draw for staff: results per size and the append-only audit trail. Staff cannot choose winners. */
export interface AdminDraw {
  phase: DrawPhase;
  entryOpensAt: string;
  closesAt: string;
  drawnAt?: string;
  drawnBy?: string;
  closedAt?: string;
  entries: number;
  sizes: DrawSize[];
  events: DrawEvent[];
}

export interface DrawRun {
  ran: boolean;
  entries: number;
  winners: number;
  waitlisted: number;
}

export interface AdminReleasePage {
  items: AdminRelease[];
  page: number;
  pageSize: number;
  total: number;
}

export interface ColourwayOption {
  colourwayId: number;
  styleCode: string;
  productName: string;
  brand: string;
  colourway: string;
  productStatus: string;
  image?: ImageView;
}

export interface ReleaseInput {
  releaseAt: string;
  purchaseLimit: number;
  membersOnly: boolean;
  earlyMinutes: number | null;
  method: ReleaseMethod;
  entryOpensAt: string | null;
}
