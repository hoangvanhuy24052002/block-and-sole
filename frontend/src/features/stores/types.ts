export interface StoreImage {
  id: number;
  url: string;
  srcSet: string;
  width: number;
  height: number;
  alt: string;
}

/** Today's hours in the store's own time zone. `opensAt` missing: closed today. `note`: holiday name. */
export interface TodayHours {
  date: string;
  opensAt?: string;
  closesAt?: string;
  openNow: boolean;
  note?: string;
}

export interface DayHours {
  day: number;
  opensAt?: string;
  closesAt?: string;
}

export interface HolidayHours {
  id: number;
  date: string;
  opensAt?: string;
  closesAt?: string;
  note: string;
}

export interface StoreSummary {
  slug: string;
  name: string;
  addressLine1: string;
  addressLine2?: string;
  city: string;
  province: string;
  postalCode: string;
  phone?: string;
  offersPickup: boolean;
  timeZone: string;
  today: TodayHours;
  directionsUrl: string;
  image?: StoreImage;
}

export type MatchedBy = 'ALL' | 'TEXT' | 'POSTAL_AREA' | 'POSTAL_REGION' | 'NONE';

export interface StoreSearch {
  stores: StoreSummary[];
  matchedBy: MatchedBy;
}

export interface StoreDetail {
  store: StoreSummary;
  description?: string;
  week: DayHours[];
  upcomingHolidays: HolidayHours[];
  images: StoreImage[];
}

export type StockLevel = 'IN_STOCK' | 'LOW' | 'OUT';

export interface StoreStock {
  productSlug: string;
  productName: string;
  brand: string;
  colours: { name: string; styleCode: string; sizes: { sku: string; size: string; level: StockLevel }[] }[];
}
