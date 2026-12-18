/** Shapes of the rewards API (backend: rewards.RewardsApi). */
import type { RewardLevel } from '@/features/cart/types';

export type { RewardLevel };

export const LEVELS: readonly RewardLevel[] = ['STARTER', 'STREET', 'GOLD', 'ELITE'];

export interface LevelView {
  code: RewardLevel;
  name: string;
  /** Dollars spent in 12 months to reach the level. */
  spend: number;
  pointsPerDollar: number;
  freeStandard: boolean;
  freeExpress: boolean;
}

export interface ProgramView {
  levels: LevelView[];
  redeemPoints: number;
  redeemValue: number;
  redeemMaxPercent: number;
  signupBonus: number;
  birthdayBonus: number;
  reviewBonus: number;
  reviewMonthlyLimit: number;
  expiryMonths: number;
  /** Elite Collector early buying window on first-come releases; 0 turns it off. */
  earlyReleaseMinutes: number;
}

export interface SummaryView {
  level: RewardLevel;
  balance: number;
  /** What the balance is worth in whole steps. */
  value: number;
  /** Spend in the last 12 months that counts for the level. */
  spend: number;
  nextLevel?: RewardLevel;
  spendToNext?: number;
  pointsPerDollar: number;
  expiresAt?: string;
  birthdayOnFile: boolean;
}

export type ActivityKind =
  | 'EARN' | 'EARN_REVERSAL' | 'REDEEM' | 'REDEEM_RETURN' | 'SIGNUP' | 'BIRTHDAY' | 'REVIEW' | 'ADJUST' | 'EXPIRE';

export interface ActivityView {
  id: number;
  kind: ActivityKind;
  points: number;
  balanceAfter: number;
  note?: string;
  orderNumber?: string;
  createdAt: string;
}

export interface HistoryPage {
  items: ActivityView[];
  page: number;
  pageSize: number;
  total: number;
}

export interface RewardsView {
  summary: SummaryView;
  history: HistoryPage;
}
