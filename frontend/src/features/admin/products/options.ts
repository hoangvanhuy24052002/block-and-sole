import { formatPrice } from '@/features/catalog/format';
import type {
  AdminProduct,
  AgeGroup,
  EditorStep,
  FilterColour,
  Gender,
  ImageType,
  ProductInput,
  ProductStatus,
  TaxCategory,
  Width,
} from '../types';

export const PRODUCT_STATUSES: readonly ProductStatus[] = ['DRAFT', 'COMING_SOON', 'ACTIVE', 'DISCONTINUED', 'ARCHIVED'];
export const GENDERS: readonly Gender[] = ['MEN', 'WOMEN', 'UNISEX', 'KIDS'];
export const AGE_GROUPS: readonly AgeGroup[] = ['BIG_KIDS', 'LITTLE_KIDS', 'INFANT_TODDLER'];
export const TAX_CATEGORIES: readonly TaxCategory[] = ['FOOTWEAR_ADULT', 'FOOTWEAR_CHILD', 'APPAREL_ADULT', 'APPAREL_CHILD', 'ACCESSORY', 'GIFT_CARD'];
export const IMAGE_TYPES: readonly ImageType[] = ['MAIN', 'FRONT', 'SIDE', 'BACK', 'TOP', 'LIFESTYLE', 'GALLERY'];
export const WIDTHS: readonly Width[] = ['STANDARD', 'NARROW', 'WIDE', 'EXTRA_WIDE'];
export const FILTER_COLOURS: readonly FilterColour[] = ['black', 'white', 'grey', 'beige', 'brown', 'red', 'orange', 'yellow',
  'green', 'blue', 'navy', 'purple', 'pink', 'multi'];
export const EDITOR_STEPS: readonly EditorStep[] = ['basics', 'details', 'colours', 'images', 'sizes', 'stock', 'review'];
export const LIVE_STATUSES: readonly ProductStatus[] = ['ACTIVE', 'COMING_SOON'];

/** Image rules from the server settings (spec section 7); the server checks them again on every upload. */
export const IMAGE_RULES = { maxBytes: 10 * 1024 * 1024, maxPerColour: 12, types: ['image/jpeg', 'image/png', 'image/webp'] };

export const formatMoney = formatPrice;

export function isLive(status: ProductStatus) {
  return LIVE_STATUSES.includes(status);
}

/** ISO instant → value for <input type="datetime-local"> in the browser's time zone. */
export function toLocalInput(iso: string | undefined | null): string {
  if (!iso) return '';
  const date = new Date(iso);
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}T${pad(date.getHours())}:${pad(date.getMinutes())}`;
}

/** <input type="datetime-local"> value → ISO instant, or null when empty. */
export function fromLocalInput(value: string): string | null {
  return value ? new Date(value).toISOString() : null;
}

/** The product as an update request, so a step can change its own fields and keep the rest. */
export function toInput(product: AdminProduct): ProductInput {
  return {
    name: product.name,
    slug: product.slug,
    brandId: product.brandId,
    gender: product.gender,
    ageGroup: product.ageGroup ?? null,
    taxCategory: product.taxCategory,
    categoryIds: product.categoryIds,
    description: product.description,
    upperMaterial: product.upperMaterial ?? '',
    material: product.material ?? '',
    soleMaterial: product.soleMaterial ?? '',
    closure: product.closure ?? '',
    cushioning: product.cushioning ?? '',
    activity: product.activity ?? '',
    waterproof: product.waterproof,
    fitNote: product.fitNote ?? '',
    tags: product.tags,
    releaseAt: product.releaseAt ?? null,
    seoTitle: product.seoTitle ?? '',
    seoDescription: product.seoDescription ?? '',
    featured: product.featured,
    version: product.version,
    fr: product.fr,
  };
}

/** A fresh product for step 1; the server fills the slug from the name. */
export function newProductInput(values: Pick<ProductInput, 'name' | 'brandId' | 'gender' | 'ageGroup' | 'taxCategory'>): ProductInput {
  return {
    ...values,
    slug: '',
    categoryIds: [],
    description: '',
    upperMaterial: '',
    material: '',
    soleMaterial: '',
    closure: '',
    cushioning: '',
    activity: '',
    waterproof: false,
    fitNote: '',
    tags: [],
    releaseAt: null,
    seoTitle: '',
    seoDescription: '',
    featured: false,
  };
}

/** Moves the item at {@code from} to {@code to} in a copy of the list (drag-and-drop and arrow buttons). */
export function moveItem<T>(list: readonly T[], from: number, to: number): T[] {
  const copy = [...list];
  if (from < 0 || from >= copy.length || to < 0 || to >= copy.length) return copy;
  const [item] = copy.splice(from, 1);
  copy.splice(to, 0, item as T);
  return copy;
}

/** Client-side check before upload (the server decides). Returns an i18n key, or null when the file looks fine. */
export function precheckImage(file: File): 'admin.images.wrongType' | 'admin.images.tooLarge' | null {
  if (!IMAGE_RULES.types.includes(file.type)) return 'admin.images.wrongType';
  if (file.size > IMAGE_RULES.maxBytes) return 'admin.images.tooLarge';
  return null;
}
