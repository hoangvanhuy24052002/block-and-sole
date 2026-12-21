/** Shapes of the admin API (backend: catalog.CatalogueAdminApi, admin.AuditApi, review.ReviewApi). */

export interface Paged<T> {
  items: T[];
  page: number;
  pageSize: number;
  total: number;
}

export interface AdminBrand {
  id: number;
  slug: string;
  name: string;
  description?: string;
  featured: boolean;
  active: boolean;
  productCount: number;
  /** Products shoppers can see now. */
  liveProductCount: number;
  /** Shown only with the brand's permission. */
  logo?: BrandLogo;
  version: number;
  updatedAt: string;
}

export interface BrandInput {
  name: string;
  slug: string;
  description: string;
  featured: boolean;
  active: boolean;
  version?: number;
}

export interface AdminCategory {
  id: number;
  parentId?: number;
  slug: string;
  path: string;
  name: string;
  description?: string;
  position: number;
  featured: boolean;
  active: boolean;
  productCount: number;
  childCount: number;
  version: number;
  updatedAt: string;
  nameFr?: string;
  descriptionFr?: string;
}

export interface CategoryInput {
  name: string;
  slug: string;
  parentId: number | null;
  description: string;
  featured: boolean;
  active: boolean;
  version?: number;
  nameFr?: string;
  descriptionFr?: string;
}

export type ModerationFilter = 'reported' | 'hidden' | 'all';
export type ReviewStatus = 'PUBLISHED' | 'HIDDEN';
export type ReportReason = 'SPAM' | 'OFFENSIVE' | 'OFF_TOPIC' | 'PERSONAL_INFO' | 'OTHER';

export interface ModerationReport {
  reason: ReportReason;
  note?: string;
  createdAt: string;
  resolved: boolean;
}

export interface ModerationReview {
  id: number;
  productName: string;
  productSlug: string;
  rating: number;
  title?: string;
  body: string;
  author: string;
  status: ReviewStatus;
  hiddenReason?: string;
  openReports: number;
  createdAt: string;
  reports: ModerationReport[];
}

/** JSON snapshot of a record, as stored in the audit log. */
export type Snapshot = Record<string, unknown>;

export interface AuditEntry {
  id: number;
  occurredAt: string;
  actorId: number;
  actorName: string;
  action: string;
  entityType: string;
  entityId: string;
  summary: string;
  before?: Snapshot;
  after?: Snapshot;
}

// --- products (backend: catalog.ProductAdminApi) -----------------------------------------------

export type ProductStatus = 'DRAFT' | 'COMING_SOON' | 'ACTIVE' | 'DISCONTINUED' | 'ARCHIVED';
export type Gender = 'MEN' | 'WOMEN' | 'UNISEX' | 'KIDS';
export type AgeGroup = 'BIG_KIDS' | 'LITTLE_KIDS' | 'INFANT_TODDLER';
export type TaxCategory = 'FOOTWEAR_ADULT' | 'FOOTWEAR_CHILD' | 'APPAREL_ADULT' | 'APPAREL_CHILD' | 'ACCESSORY' | 'GIFT_CARD';
export type ImageType = 'MAIN' | 'FRONT' | 'SIDE' | 'BACK' | 'TOP' | 'LIFESTYLE' | 'GALLERY';
export type Width = 'NARROW' | 'STANDARD' | 'WIDE' | 'EXTRA_WIDE';
export type FilterColour = 'black' | 'white' | 'grey' | 'beige' | 'brown' | 'red' | 'orange' | 'yellow' | 'green' | 'blue'
  | 'navy' | 'purple' | 'pink' | 'multi';
/** Steps of the add-a-shoe flow; the publish checklist points at them. */
export type EditorStep = 'basics' | 'details' | 'colours' | 'images' | 'sizes' | 'stock' | 'review';

export interface ProductRow {
  id: number;
  slug: string;
  name: string;
  brandId: number;
  brandName: string;
  status: ProductStatus;
  colourCount: number;
  sizeCount: number;
  minPrice?: number;
  maxPrice?: number;
  onHand: number;
  thumbnailUrl?: string;
  imageIssues: number;
  version: number;
  updatedAt: string;
}

export interface ChecklistItem {
  key: string;
  step: EditorStep;
  colourwayId?: number;
  message: string;
}

export interface StockLevel {
  locationId: number;
  onHand: number;
  reserved: number;
}

export interface AdminVariant {
  id: number;
  sku: string;
  sizeLabel: string;
  sizeSystem: string;
  sizeSort: number;
  width: Width;
  barcode?: string;
  weightGrams?: number;
  active: boolean;
  stock: StockLevel[];
  version: number;
}

export interface AdminImage {
  id: number;
  type: ImageType;
  url: string;
  thumbnailUrl: string;
  altText?: string;
  position: number;
  primary: boolean;
  width?: number;
  height?: number;
  fileSize?: number;
  format?: string;
  status: 'PROCESSING' | 'READY' | 'FAILED';
  failureReason?: string;
  source?: string;
  licence?: string;
  credit?: string;
  illustrative: boolean;
  version: number;
}

export interface AdminColourway {
  id: number;
  styleCode: string;
  name: string;
  filterColour: FilterColour;
  regularPrice: number;
  salePrice?: number;
  saleStartsAt?: string;
  saleEndsAt?: string;
  /** Present only for staff who may see cost prices. */
  costPrice?: number;
  position: number;
  active: boolean;
  images: AdminImage[];
  variants: AdminVariant[];
  version: number;
}

export interface AdminProduct {
  id: number;
  slug: string;
  name: string;
  brandId: number;
  brandName: string;
  brandActive: boolean;
  gender: Gender;
  ageGroup?: AgeGroup;
  taxCategory: TaxCategory;
  categoryIds: number[];
  description: string;
  upperMaterial?: string;
  material?: string;
  soleMaterial?: string;
  closure?: string;
  cushioning?: string;
  activity?: string;
  waterproof: boolean;
  fitNote?: string;
  tags: string[];
  releaseAt?: string;
  seoTitle?: string;
  seoDescription?: string;
  featured: boolean;
  status: ProductStatus;
  publishedAt?: string;
  colourways: AdminColourway[];
  checklist: ChecklistItem[];
  deletable: boolean;
  version: number;
  updatedAt: string;
  fr?: ProductFr;
}

/** A product's optional French (D112). Names and spec values are never translated. */
export interface ProductFr {
  description?: string;
  fitNote?: string;
  seoTitle?: string;
  seoDescription?: string;
}

export interface ProductInput {
  name: string;
  slug: string;
  brandId: number;
  gender: Gender;
  ageGroup: AgeGroup | null;
  taxCategory: TaxCategory;
  categoryIds: number[];
  description: string;
  upperMaterial: string;
  material: string;
  soleMaterial: string;
  closure: string;
  cushioning: string;
  activity: string;
  waterproof: boolean;
  fitNote: string;
  tags: string[];
  releaseAt: string | null;
  seoTitle: string;
  seoDescription: string;
  featured: boolean;
  version?: number;
  fr?: ProductFr;
}

export interface ColourwayInput {
  styleCode: string;
  name: string;
  filterColour: FilterColour;
  regularPrice: number;
  salePrice: number | null;
  saleStartsAt: string | null;
  saleEndsAt: string | null;
  costPrice: number | null;
  active: boolean;
  version?: number;
}

export interface SizeSystem {
  code: string;
  sizes: string[];
}

export interface StockLocation {
  id: number;
  code: string;
  name: string;
  type: 'WAREHOUSE' | 'STORE';
  shipsOnline: boolean;
}

export interface ImageIssue {
  productId: number;
  productName: string;
  productStatus: ProductStatus;
  colourwayId: number;
  colourName: string;
  styleCode: string;
  noPrimary: boolean;
  primaryWithoutAlt: boolean;
  missingAlt: number;
  failed: number;
}

export type PriceMode = 'PERCENT_OFF' | 'SALE_PRICE' | 'CLEAR_SALE' | 'REGULAR_PRICE' | 'REGULAR_PERCENT';

export interface PriceSet {
  regularPrice: number;
  salePrice?: number;
  saleStartsAt?: string;
  saleEndsAt?: string;
}

export interface BulkPriceRow {
  colourwayId: number;
  productId: number;
  productName: string;
  colourName: string;
  styleCode: string;
  before: PriceSet;
  after: PriceSet;
  error?: string;
}

export interface BulkPriceResult {
  applied: boolean;
  changed: number;
  rows: BulkPriceRow[];
}

export interface ImportError {
  line: number;
  column?: string;
  message: string;
}

export interface ImportResult {
  applied: boolean;
  rows: number;
  counts: {
    productsCreated: number;
    productsUpdated: number;
    coloursCreated: number;
    coloursUpdated: number;
    sizesCreated: number;
    sizesUpdated: number;
  };
  errors: ImportError[];
  errorsTruncated: boolean;
}

export interface BrandLogo {
  url: string;
  width: number;
  height: number;
  permission: string;
}
