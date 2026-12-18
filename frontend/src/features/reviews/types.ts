/** Reviews and ratings (backend: review.ReviewApi). */
export type Fit = 'SMALL' | 'TRUE' | 'LARGE';

export interface ReviewPhoto {
  id: number;
  url: string;
  srcSet: string;
  width: number;
  height: number;
}

export interface Review {
  id: number;
  rating: number;
  title: string;
  body: string;
  fit?: Fit;
  size?: string;
  author: string;
  verifiedPurchase: boolean;
  /** The author got Rewards points for this review (never depends on the rating). */
  rewarded?: boolean;
  demo: boolean;
  helpfulCount: number;
  votedHelpful: boolean;
  mine: boolean;
  createdAt: string;
  edited: boolean;
  photos: ReviewPhoto[];
}

export interface MyReview {
  id: number;
  productName: string;
  productSlug?: string;
  rating: number;
  title: string;
  body: string;
  fit?: Fit;
  size?: string;
  status: 'PUBLISHED' | 'HIDDEN';
  hiddenReason?: string;
  createdAt: string;
  photos: ReviewPhoto[];
}

export interface ReviewSummary {
  average: number;
  count: number;
  distribution: Array<{ stars: number; count: number }>;
  fit: { small: number; trueToSize: number; large: number };
}

export interface ReviewPage {
  summary: ReviewSummary;
  items: Review[];
  page: number;
  pageSize: number;
  total: number;
  myReview?: MyReview;
  canWrite: boolean;
}

export interface ReviewInput {
  rating: number;
  title: string;
  body: string;
  fit?: Fit;
  size?: string;
}

export type ReviewSort = 'newest' | 'helpful' | 'highest' | 'lowest';

export interface ReviewFilters {
  sort: ReviewSort;
  rating?: number;
  photos: boolean;
  page: number;
}

export type ReportReason = 'SPAM' | 'OFFENSIVE' | 'OFF_TOPIC' | 'PERSONAL_INFO' | 'OTHER';
