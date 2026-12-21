/** Marketing email (Phase 15, D101–D107). */
export const TOPICS = ['NEWS', 'RELEASES', 'PRICE_DROPS'] as const;
export type Topic = (typeof TOPICS)[number];

export interface TopicState {
  topic: Topic;
  label: string;
  subscribed: boolean;
  /** Signed up from the footer and not confirmed by email yet. */
  waiting: boolean;
}

export interface MarketingPreferences {
  email: string;
  emailVerified: boolean;
  topics: TopicState[];
}

export interface UnsubscribeView {
  /** Half hidden, like a•••@example.com. */
  email: string;
  topics: Topic[];
  /** The topic of the campaign the link came from, if any. */
  campaignTopic: Topic | null;
}
