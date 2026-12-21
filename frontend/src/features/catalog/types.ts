/** Mirrors backend catalog.CatalogueViews. Money arrives as JSON numbers in CAD. */

export interface ImageView {
  id: number;
  type: string;
  url: string;
  srcSet: string;
  width: number;
  height: number;
  alt?: string;
  illustrative: boolean;
  credit?: string;
}

export interface BrandLink {
  slug: string;
  name: string;
}

export interface NavLink {
  path: string;
  name: string;
  productCount: number;
}

export interface NavDepartment {
  path: string;
  name: string;
  children: NavLink[];
}

export interface Navigation {
  departments: NavDepartment[];
  featuredBrands: BrandLink[];
}

export interface BrandEntry {
  slug: string;
  name: string;
  description?: string;
  featured: boolean;
  productCount: number;
  /** Shown only when the store has permission to use it. */
  logoUrl?: string;
}

export interface Crumb {
  label: string;
  href?: string;
}

export interface ProductCard {
  slug: string;
  name: string;
  brand: string;
  colourway: string;
  styleCode: string;
  colourCount: number;
  price: number;
  regularPrice: number;
  discountPercent: number;
  currency: string;
  soldOut: boolean;
  comingSoon: boolean;
  isNew: boolean;
  releaseAt?: string;
  image: ImageView;
  hoverImage?: ImageView;
}

export interface FacetValue {
  value: string;
  label: string;
  count: number;
}

export interface SizeFacet {
  system: string;
  label: string;
  values: FacetValue[];
}

export interface Facets {
  categories: FacetValue[];
  brands: FacetValue[];
  genders: FacetValue[];
  sizes: SizeFacet[];
  widths: FacetValue[];
  colours: FacetValue[];
  materials: FacetValue[];
  activities: FacetValue[];
  prices: FacetValue[];
  onSale: number;
  available: number;
}

export interface ProductPage {
  items: ProductCard[];
  total: number;
  page: number;
  pageSize: number;
  facets: Facets;
  heading: { title: string; description?: string; breadcrumbs: Crumb[] };
  search?: { query: string; didYouMean?: string; popular: string[] };
}

export interface VariantView {
  sku: string;
  size: string;
  sizeSystem: string;
  width: string;
}

export interface ColourwayView {
  styleCode: string;
  name: string;
  filterColour: string;
  price: number;
  regularPrice: number;
  discountPercent: number;
  currency: string;
  images: ImageView[];
  variants: VariantView[];
}

export interface ProductDetail {
  id: number;
  slug: string;
  name: string;
  status: string;
  brand: BrandLink;
  gender: string;
  ageGroup?: string;
  description: string;
  specs: {
    upperMaterial?: string;
    soleMaterial?: string;
    closure?: string;
    cushioning?: string;
    activity?: string;
    waterproof: boolean;
    fitNote?: string;
  };
  tags: string[];
  releaseAt?: string;
  comingSoon: boolean;
  breadcrumbs: Crumb[];
  colourways: ColourwayView[];
  seoTitle?: string;
  seoDescription?: string;
  related: ProductCard[];
  /** "en" on a French page when the description has no French yet (D112). */
  descriptionLang?: 'en';
}

export interface SkuAvailability {
  sku: string;
  state: 'IN_STOCK' | 'LOW' | 'SOLD_OUT';
  remaining?: number;
}

export interface SizeRow {
  system: string;
  label: string;
  usMen?: number;
  usWomen?: number;
  uk?: string;
  eu?: number;
  cm?: number;
}

export interface Suggestions {
  query: string;
  products: ProductCard[];
  brands: Array<{ label: string; href: string }>;
  categories: Array<{ label: string; href: string }>;
  searches: string[];
}

export interface HomeMedia {
  url: string;
  srcSet: string;
  width: number;
  height: number;
  alt: string;
  credit?: string;
  creditUrl?: string;
}

export interface HomeSection {
  key: string;
  /** Campaign blocks, or a product list whose title (headline) and intro (body) admins set. */
  type: 'HERO' | 'EDITORIAL' | 'BANNER' | 'NEW_ARRIVALS' | 'CATEGORIES' | 'TRENDING' | 'UPCOMING' | 'BRANDS' | 'SALE' | 'REWARDS';
  eyebrow?: string;
  headline: string;
  verticalText?: string;
  panelTitle?: string;
  body?: string;
  ctaLabel?: string;
  ctaHref?: string;
  primary?: HomeMedia;
  secondary?: HomeMedia;
  /** "en" on a French page when this block has no French yet (D112). */
  lang?: 'en';
}

export interface HomeContent {
  sections: HomeSection[];
  newArrivals: ProductCard[];
  trending: ProductCard[];
  upcoming: ProductCard[];
  sale: ProductCard[];
  categories: Array<{ path: string; name: string; productCount: number; image: ImageView }>;
  featuredBrands: BrandLink[];
}
