/** Shapes of /api/v1/account (backend: customer.AccountApi). */
export interface Profile {
  email: string;
  emailVerified: boolean;
  firstName: string;
  lastName: string;
  phone?: string;
  birthDate?: string;
}

export interface ProfileInput {
  firstName: string;
  lastName: string;
  phone: string | null;
  birthDate: string | null;
}

export interface Address {
  id: number;
  firstName: string;
  lastName: string;
  company?: string;
  line1: string;
  line2?: string;
  city: string;
  province: string;
  postalCode: string;
  country: string;
  phone?: string;
  isDefault: boolean;
}

export interface AddressInput {
  firstName: string;
  lastName: string;
  company: string;
  line1: string;
  line2: string;
  city: string;
  province: string;
  postalCode: string;
  phone: string;
  makeDefault: boolean;
}

export const PROVINCES = ['AB', 'BC', 'MB', 'NB', 'NL', 'NS', 'NT', 'NU', 'ON', 'PE', 'QC', 'SK', 'YT'] as const;
