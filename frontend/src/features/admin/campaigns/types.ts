import type { Topic } from '@/features/marketing/types';

/** Email campaigns (Phase 15, D103–D107). */
export const CAMPAIGN_STATUSES = ['DRAFT', 'SCHEDULED', 'SENDING', 'PAUSED', 'SENT', 'CANCELLED'] as const;
export type CampaignStatus = (typeof CAMPAIGN_STATUSES)[number];
export const CAMPAIGN_TOPICS = ['NEWS', 'RELEASES'] as const satisfies readonly Topic[];
export const BLOCK_TYPES = ['HEADING', 'TEXT', 'IMAGE', 'BUTTON', 'PRODUCTS'] as const;
export type BlockType = (typeof BLOCK_TYPES)[number];
export const LEVELS = ['STARTER', 'STREET', 'GOLD', 'ELITE'] as const;

export interface Block {
  type: BlockType;
  text?: string | null;
  mediaId?: number | null;
  alt?: string | null;
  label?: string | null;
  path?: string | null;
  colourwayIds?: number[] | null;
}

export interface Audience {
  provinces: string[];
  levels: string[];
  boughtWithinDays: number | null;
  neverBought: boolean;
  brandIds: number[];
}

export interface CampaignInput {
  name: string;
  topic: Topic;
  subject: string;
  preheader: string;
  blocks: Block[];
  audience: Audience;
  version?: number;
}

export interface Results {
  recipients: number;
  queued: number;
  sent: number;
  failed: number;
  skipped: number;
  waiting: number;
  unsubscribed: number;
  clickers: number;
  clicks: number;
  orders: number;
  sales: number;
}

export interface CampaignView {
  id: number;
  name: string;
  topic: Topic;
  subject: string;
  preheader?: string | null;
  blocks: Block[];
  audience: Audience;
  status: CampaignStatus;
  scheduledAt?: string | null;
  startedAt?: string | null;
  finishedAt?: string | null;
  createdBy?: string | null;
  createdAt: string;
  updatedAt: string;
  version: number;
  results: Results;
  links: { path: string; clicks: number }[];
  /** Settings has the mailing address and support email every marketing email must show. */
  senderReady: boolean;
}

export interface CampaignRow {
  id: number;
  name: string;
  topic: Topic;
  subject: string;
  status: CampaignStatus;
  scheduledAt?: string | null;
  startedAt?: string | null;
  finishedAt?: string | null;
  recipients: number;
  sent: number;
  updatedAt: string;
}

export interface ProductPick {
  colourwayId: number;
  productName: string;
  brandName: string;
  colourName: string;
  price: number;
  imageUrl?: string | null;
  live: boolean;
}

export interface SubscriberRow {
  id: number;
  email: string;
  account: boolean;
  topics: Topic[];
  waiting: Topic[];
  createdAt: string;
}

export type ConsentSource = 'FOOTER' | 'ACCOUNT' | 'REGISTRATION' | 'CHECKOUT' | 'EMAIL_LINK' | 'ADMIN';

export interface SubscriberDetail {
  subscriber: SubscriberRow;
  history: { topic?: Topic | null; action: 'GRANTED' | 'CONFIRMED' | 'WITHDRAWN'; source: ConsentSource; campaign?: string | null; at: string }[];
}
