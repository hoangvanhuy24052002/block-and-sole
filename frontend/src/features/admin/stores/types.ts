import type { DayHours, HolidayHours, StoreImage } from '@/features/stores/types';

export const TIME_ZONES = [
  'America/St_Johns', 'America/Halifax', 'America/Moncton', 'America/Toronto', 'America/Winnipeg',
  'America/Regina', 'America/Edmonton', 'America/Vancouver', 'America/Whitehorse',
] as const;

export interface AdminStoreRow {
  id: number;
  code: string;
  name: string;
  city?: string;
  province?: string;
  slug?: string;
  listed: boolean;
  offersPickup: boolean;
  active: boolean;
  images: number;
}

export interface AdminStore {
  id: number;
  code: string;
  name: string;
  active: boolean;
  slug?: string;
  addressLine1?: string;
  addressLine2?: string;
  city?: string;
  province?: string;
  postalCode?: string;
  phone?: string;
  description?: string;
  timeZone: string;
  offersPickup: boolean;
  listed: boolean;
  week: DayHours[];
  holidays: HolidayHours[];
  images: StoreImage[];
  version: number;
}

export interface DetailsInput {
  slug: string;
  addressLine1: string;
  addressLine2?: string;
  city: string;
  province: string;
  postalCode: string;
  phone?: string;
  description?: string;
  timeZone: string;
  offersPickup: boolean;
  listed: boolean;
  version: number;
}

export interface DayInput {
  day: number;
  opensAt?: string;
  closesAt?: string;
}

export interface HolidayInput {
  date: string;
  opensAt?: string;
  closesAt?: string;
  note: string;
}
