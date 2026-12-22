import type { RewardLevel } from '@/features/cart/types';

/** Admin shapes for coupons, promotions, homepage content, help content and settings (Phase 10a). */

export type OfferType = 'PERCENT' | 'FIXED' | 'FREE_SHIPPING' | 'BUY_X_GET_Y';
export type OfferStatus = 'LIVE' | 'SCHEDULED' | 'ENDED' | 'PAUSED' | 'USED_UP';
export type TargetType = 'PRODUCT' | 'BRAND' | 'CATEGORY';
export type OfferKind = 'coupons' | 'promotions';

export interface TargetView {
  type: TargetType;
  id: number;
  name: string;
  excluded: boolean;
}

export interface TargetOption {
  type: TargetType;
  id: number;
  name: string;
}

export interface OfferRow {
  id: number;
  code?: string;
  name?: string;
  type: OfferType;
  value?: number;
  buyQuantity?: number;
  getQuantity?: number;
  startsAt?: string;
  endsAt?: string;
  status: OfferStatus;
  timesUsed: number;
  totalLimit?: number;
  paidUses: number;
  discountGiven?: number;
  membersOnly: boolean;
  stackable: boolean;
  version: number;
}

export interface OfferPage {
  items: OfferRow[];
  page: number;
  pageSize: number;
  total: number;
}

/** Fields shared by coupons and promotions. */
interface OfferBase {
  id: number;
  description?: string;
  type: OfferType;
  value?: number;
  buyQuantity?: number;
  getQuantity?: number;
  startsAt?: string;
  endsAt?: string;
  minSpend?: number;
  membersOnly: boolean;
  /** Lowest Block & Sole Rewards level that gets the offer; absent for everyone. */
  minLevel?: RewardLevel;
  includeReleases: boolean;
  active: boolean;
  paidUses: number;
  status: OfferStatus;
  targets: TargetView[];
  deletable: boolean;
  version: number;
}

export interface CouponView extends OfferBase {
  code: string;
  description: string;
  totalLimit?: number;
  perCustomerLimit?: number;
  firstOrderOnly: boolean;
  stackable: boolean;
  timesUsed: number;
}

export interface PromotionView extends OfferBase {
  name: string;
  discountGiven?: number;
  /** Early sale access: this level and up get the promotion from earlyStartsAt. */
  earlyLevel?: RewardLevel;
  earlyStartsAt?: string;
}

export interface TargetInput {
  type: TargetType;
  id: number;
  excluded: boolean;
}

interface OfferInputBase {
  type: OfferType;
  value?: number;
  buyQuantity?: number;
  getQuantity?: number;
  startsAt?: string;
  endsAt?: string;
  minSpend?: number;
  membersOnly: boolean;
  minLevel?: RewardLevel;
  includeReleases: boolean;
  active: boolean;
  targets: TargetInput[];
  version?: number;
}

export interface CouponInput extends OfferInputBase {
  code: string;
  description: string;
  totalLimit?: number;
  perCustomerLimit?: number;
  firstOrderOnly: boolean;
  stackable: boolean;
}

export interface PromotionInput extends OfferInputBase {
  name: string;
  description?: string;
  earlyLevel?: RewardLevel;
  earlyStartsAt?: string;
}

// --- homepage ------------------------------------------------------------------------------------

export type SectionType = 'HERO' | 'EDITORIAL' | 'BANNER' | 'NEW_ARRIVALS' | 'CATEGORIES' | 'TRENDING' | 'UPCOMING'
  | 'BRANDS' | 'SALE' | 'REWARDS';
export type SectionStatus = 'LIVE' | 'SCHEDULED' | 'ENDED' | 'HIDDEN';

/** Section types an admin can add; the product lists are always there and can only be hidden. */
export const CAMPAIGN_TYPES = ['HERO', 'EDITORIAL', 'BANNER'] as const satisfies readonly SectionType[];

export function isRail(type: SectionType): boolean {
  return !(CAMPAIGN_TYPES as readonly SectionType[]).includes(type);
}

export interface MediaView {
  id: number;
  url: string;
  width: number;
  height: number;
  alt: string;
  source: string;
  licence: string;
  credit?: string;
  creditUrl?: string;
}

export interface SectionView {
  id: number;
  key: string;
  type: SectionType;
  position: number;
  visible: boolean;
  startsAt?: string;
  endsAt?: string;
  status: SectionStatus;
  eyebrow?: string;
  headline: string;
  verticalText?: string;
  panelTitle?: string;
  body?: string;
  ctaLabel?: string;
  ctaHref?: string;
  primary?: MediaView;
  deletable: boolean;
  version: number;
  fr?: SectionFr;
}

/** The optional French of a section (D112); empty fields show the English on French pages. */
export interface SectionFr {
  eyebrow?: string;
  headline?: string;
  verticalText?: string;
  panelTitle?: string;
  body?: string;
  ctaLabel?: string;
}

export interface SectionInput {
  type: SectionType;
  visible: boolean;
  startsAt?: string;
  endsAt?: string;
  eyebrow?: string;
  headline: string;
  verticalText?: string;
  panelTitle?: string;
  body?: string;
  ctaLabel?: string;
  ctaHref?: string;
  primaryAssetId?: number;
  version?: number;
  fr?: SectionFr;
}

export interface MediaUpload {
  file: File;
  alt: string;
  source: string;
  licence: string;
  credit?: string;
  creditUrl?: string;
}

// --- help content --------------------------------------------------------------------------------

export const FAQ_TOPICS = ['ORDERS', 'SHIPPING', 'PAYMENT', 'RETURNS', 'SIZING', 'PRODUCTS', 'ACCOUNT'] as const;
export type FaqTopic = (typeof FAQ_TOPICS)[number];
export const FOOTER_COLUMNS = ['SHOP', 'HELP', 'ABOUT'] as const;
export type FooterColumn = (typeof FOOTER_COLUMNS)[number];

export interface FaqView {
  id: number;
  topic: FaqTopic;
  question: string;
  answer: string;
  position: number;
  visible: boolean;
  version: number;
  questionFr?: string;
  answerFr?: string;
}

export interface FaqInput {
  topic: FaqTopic;
  question: string;
  answer: string;
  visible: boolean;
  version?: number;
  questionFr?: string;
  answerFr?: string;
}

export interface FooterLinkView {
  id: number;
  column: FooterColumn;
  label: string;
  href: string;
  position: number;
  visible: boolean;
  version: number;
  labelFr?: string;
}

export interface FooterLinkInput {
  column: FooterColumn;
  label: string;
  href: string;
  visible: boolean;
  version?: number;
  labelFr?: string;
}

export interface PageView {
  slug: string;
  title: string;
  body: string;
  legalReviewed: boolean;
  updatedAt: string;
  version: number;
  titleFr?: string;
  bodyFr?: string;
}

export interface PageInput {
  title: string;
  body: string;
  legalReviewed: boolean;
  version: number;
  titleFr?: string;
  bodyFr?: string;
}

// --- settings ------------------------------------------------------------------------------------

export type SettingKind = 'TEXT' | 'LONG_TEXT' | 'EMAIL' | 'PHONE' | 'URL' | 'MONEY' | 'INTEGER' | 'READ_ONLY';
export const SETTING_GROUPS = ['store', 'delivery', 'returns', 'rewards', 'inventory', 'social'] as const;
export type SettingGroup = (typeof SETTING_GROUPS)[number];

export interface SettingItem {
  key: string;
  group: SettingGroup;
  kind: SettingKind;
  value: string;
  description: string;
  required: boolean;
  maxLength: number;
  min?: string;
  max?: string;
  version: number;
}

export interface Integrations {
  paymentConfigured: boolean;
  paymentMode?: 'TEST' | 'LIVE' | 'UNKNOWN';
  paymentWebhookConfigured: boolean;
  emailConfigured: boolean;
  emailFrom?: string;
  emailFailedLastWeek: number;
  emailWaitingOverHour: number;
  imageStorage: string;
  /** Refunds the provider refused until the retries ran out, and their newest orders. */
  refundsFailed: number;
  refundsFailedOrders: string[];
}

export interface SettingsView {
  settings: SettingItem[];
  integrations: Integrations;
}

export interface SettingChange {
  key: string;
  value: string;
  version: number;
}

/** The ids with the item at `index` swapped with its neighbour (`by` -1: up, 1: down). */
export function moveId(ids: readonly number[], index: number, by: -1 | 1): number[] {
  const other = index + by;
  return ids.map((id, i) => (i === index ? (ids[other] ?? id) : i === other ? (ids[index] ?? id) : id));
}
