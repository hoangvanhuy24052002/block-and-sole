export interface PeopleStore {
  id: number;
  code: string;
  name: string;
}

export interface PersonNote {
  id: number;
  body: string;
  author?: string;
  createdAt: string;
}

export interface RoleView {
  code: string;
  name: string;
  description: string;
  permissions: string[];
  /** False for roles the signed-in admin may not hand out. */
  grantable: boolean;
}

export type StaffStatus = 'INVITED' | 'ACTIVE' | 'DISABLED';

export interface StaffRow {
  id: number;
  firstName: string;
  lastName: string;
  email: string;
  status: StaffStatus;
  statusReason?: string;
  roles: string[];
  store?: PeopleStore;
  twoStep: boolean;
  lastLoginAt?: string;
  createdAt: string;
  inviteExpiresAt?: string;
  self: boolean;
  version: number;
}

export interface InviteInput {
  email: string;
  firstName: string;
  lastName: string;
  roles: string[];
  storeId?: number;
}

export type CustomerStatus = 'ACTIVE' | 'SUSPENDED' | 'DISABLED' | 'DELETED';

export interface CustomerRow {
  id: number;
  firstName: string;
  lastName: string;
  email: string;
  status: CustomerStatus;
  emailVerified: boolean;
  orders: number;
  spent: number;
  lastOrderAt?: string;
  createdAt: string;
}

export interface CustomerView {
  id: number;
  firstName: string;
  lastName: string;
  email: string;
  phone?: string;
  status: CustomerStatus;
  statusReason?: string;
  statusChangedAt?: string;
  emailVerified: boolean;
  createdAt: string;
  lastLoginAt?: string;
  orders: number;
  spent: number;
  refunded: number;
  addresses: { name: string; lines: string[]; phone?: string; isDefault: boolean }[];
  recentOrders: { orderNumber: string; status: string; paymentStatus: string; total: number; refundedTotal: number; createdAt: string }[];
  notes: PersonNote[];
  /** Whether the signed-in admin may open the orders (order.view). */
  canSeeOrders: boolean;
}
