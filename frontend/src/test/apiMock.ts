import { vi } from 'vitest';
import type { HomeContent, ImageView, Navigation, ProductCard, ProductDetail, ProductPage } from '@/features/catalog/types';

/** Test-only fixtures. Shapes mirror the real API; values are made up for tests. */
export const SITE = {
  storeName: 'Block & Sole',
  slogan: 'THE CULTURE. THE COMFORT. THE SOLE.',
  announcement: 'Free standard shipping on orders of $99 or more',
  supportEmail: 'support@blockandsole.ca',
  country: 'CA',
  currency: 'CAD',
  deliveryNote: 'Standard delivery in 3–7 business days.',
  returnWindowDays: 30,
  social: [],
};

export const IMAGE: ImageView = {
  id: 1,
  type: 'ILLUSTRATIVE',
  url: '/media/test-w1280.jpg',
  srcSet: '/media/test-w640.jpg 640w, /media/test-w1280.jpg 1280w',
  width: 1280,
  height: 1280,
  alt: 'Test shoe, side view',
  illustrative: true,
};

export function card(overrides: Partial<ProductCard> = {}): ProductCard {
  return {
    slug: 'test-runner',
    name: 'Test Runner',
    brand: 'Northline',
    colourway: 'Black/White',
    styleCode: 'NOR-1001-100',
    colourCount: 2,
    price: 120,
    regularPrice: 150,
    discountPercent: 20,
    currency: 'CAD',
    soldOut: false,
    comingSoon: false,
    isNew: true,
    image: IMAGE,
    ...overrides,
  };
}

export const NAVIGATION: Navigation = {
  departments: [
    { path: 'men', name: 'Men', children: [{ path: 'men/running', name: 'Running', productCount: 4 }] },
  ],
  featuredBrands: [{ slug: 'northline', name: 'Northline' }],
};

export const HOME: HomeContent = {
  sections: [
    { key: 'home-hero', type: 'HERO', headline: 'Step into what’s next.', ctaLabel: 'Shop new', ctaHref: '/new-arrivals' },
    { key: 'rail-new-arrivals', type: 'NEW_ARRIVALS', headline: 'New arrivals' },
    { key: 'rail-brands', type: 'BRANDS', headline: 'Featured brands' },
  ],
  newArrivals: [card()],
  trending: [],
  upcoming: [],
  sale: [],
  categories: [],
  featuredBrands: [{ slug: 'northline', name: 'Northline' }],
};

export function listPage(overrides: Partial<ProductPage> = {}): ProductPage {
  return {
    items: [card()],
    total: 1,
    page: 1,
    pageSize: 24,
    facets: {
      categories: [],
      brands: [{ value: 'northline', label: 'Northline', count: 1 }],
      genders: [],
      sizes: [],
      widths: [],
      colours: [{ value: 'black', label: 'black', count: 1 }],
      materials: [],
      activities: [],
      prices: [],
      onSale: 1,
      available: 1,
    },
    heading: { title: "Men's Running", breadcrumbs: [{ label: 'Home', href: '/' }, { label: "Men's Running" }] },
    ...overrides,
  };
}

export const PRODUCT: ProductDetail = {
  id: 1,
  slug: 'test-runner',
  name: 'Test Runner',
  status: 'ACTIVE',
  brand: { slug: 'northline', name: 'Northline' },
  gender: 'MEN',
  description: 'A light daily trainer.',
  specs: { upperMaterial: 'Engineered mesh', waterproof: false },
  tags: [],
  comingSoon: false,
  breadcrumbs: [{ label: 'Home', href: '/' }, { label: 'Test Runner' }],
  colourways: [
    {
      styleCode: 'NOR-1001-100',
      name: 'Black/White',
      filterColour: 'black',
      price: 120,
      regularPrice: 150,
      discountPercent: 20,
      currency: 'CAD',
      images: [IMAGE, { ...IMAGE, id: 2, alt: 'Test shoe, top view' }],
      variants: [
        { sku: 'S-9', size: '9', sizeSystem: 'US_M', width: 'STANDARD' },
        { sku: 'S-10', size: '10', sizeSystem: 'US_M', width: 'STANDARD' },
        { sku: 'S-11', size: '11', sizeSystem: 'US_M', width: 'STANDARD' },
      ],
    },
  ],
  related: [],
};

export const AVAILABILITY = {
  slug: 'test-runner',
  skus: [
    { sku: 'S-9', state: 'IN_STOCK' },
    { sku: 'S-10', state: 'LOW', remaining: 2 },
    { sku: 'S-11', state: 'SOLD_OUT' },
  ],
};

type Handler = (url: URL) => unknown;

/** Routes fetch by API path. Unlisted paths answer 404 Problem Details, like the real API. */
export function mockApi(routes: Record<string, unknown | Handler>) {
  const calls: URL[] = [];
  vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) => {
    const url = new URL(typeof input === 'string' ? input : input instanceof URL ? input.href : input.url, 'http://localhost');
    calls.push(url);
    const path = url.pathname.replace(/^\/api\/v1/, '');
    const route = routes[path];
    if (route === undefined) {
      return new Response(JSON.stringify({ title: 'Not found', status: 404, code: 'NOT_FOUND' }), {
        status: 404,
        headers: { 'Content-Type': 'application/problem+json' },
      });
    }
    const body = typeof route === 'function' ? await (route as Handler)(url) : route;
    if (body instanceof Response) return body;
    return new Response(JSON.stringify(body), { status: 200, headers: { 'Content-Type': 'application/json' } });
  });
  return calls;
}

/** The requests sent to an API path so far, with their Idempotency-Key and JSON body. Call after {@link mockApi}. */
export function sentTo(path: string) {
  return vi.mocked(globalThis.fetch).mock.calls
    .filter(([input]) => new URL(String(input), 'http://localhost').pathname === `/api/v1${path}`)
    .map(([, init]) => ({
      key: new Headers(init?.headers).get('Idempotency-Key'),
      body: init?.body ? JSON.parse(String(init.body)) as Record<string, unknown> : undefined,
    }));
}

/** A Problem Details error response, for routes that should fail. */
export function problem(status: number, code: string, detail: string, errors?: Array<{ field: string; code: string; message: string }>) {
  return new Response(JSON.stringify({ status, code, detail, errors }), {
    status,
    headers: { 'Content-Type': 'application/problem+json' },
  });
}

export const ANONYMOUS = { authenticated: false };

export function signedIn(overrides: Record<string, unknown> = {}) {
  return {
    authenticated: true,
    user: {
      id: 7,
      email: 'avery@example.com',
      firstName: 'Avery',
      lastName: 'Stone',
      emailVerified: true,
      permissions: ['account.manage'],
      mfa: 'NOT_REQUIRED',
      ...overrides,
    },
  };
}
