import {
  Boxes, ClipboardList, Factory, FolderTree, ImageOff, MapPin, MessageSquareWarning, Package, ScrollText, ShoppingBag, Store,
  Tags, Truck, UserCog, Users,
  type LucideIcon,
} from 'lucide-react';
import type { SessionUser } from '@/features/auth/types';
import { hasPermission } from './access';

export { canUseAdmin, hasPermission } from './access';

export type AdminGroup = 'sales' | 'catalogue' | 'inventory' | 'people' | 'system';
export type AdminPage = 'orders' | 'pickups' | 'customers' | 'staff' | 'products' | 'imageIssues' | 'brands' | 'categories' | 'reviews' | 'stock' | 'transfers'
  | 'purchaseOrders' | 'suppliers' | 'locations' | 'audit';

export interface AdminNavItem {
  id: AdminPage;
  group: AdminGroup;
  path: string;
  icon: LucideIcon;
  /** Server permission the page needs; the API checks it again on every request. */
  permission: string;
}

/**
 * Admin pages that exist, in sidebar order. Groups from the spec (Sales, Inventory, Marketing, Customers,
 * Reports) appear only once their first page is built (no dead links, D7).
 */
export const ADMIN_NAV: readonly AdminNavItem[] = [
  { id: 'orders', group: 'sales', path: '/admin/orders', icon: ShoppingBag, permission: 'order.view' },
  { id: 'pickups', group: 'sales', path: '/admin/pickups', icon: Store, permission: 'pickup.manage' },
  { id: 'products', group: 'catalogue', path: '/admin/products', icon: Package, permission: 'product.manage' },
  { id: 'imageIssues', group: 'catalogue', path: '/admin/image-issues', icon: ImageOff, permission: 'product.manage' },
  { id: 'brands', group: 'catalogue', path: '/admin/brands', icon: Tags, permission: 'product.manage' },
  { id: 'categories', group: 'catalogue', path: '/admin/categories', icon: FolderTree, permission: 'product.manage' },
  { id: 'reviews', group: 'catalogue', path: '/admin/reviews', icon: MessageSquareWarning, permission: 'review.moderate' },
  { id: 'stock', group: 'inventory', path: '/admin/stock', icon: Boxes, permission: 'stock.view' },
  { id: 'transfers', group: 'inventory', path: '/admin/transfers', icon: Truck, permission: 'transfer.manage' },
  { id: 'purchaseOrders', group: 'inventory', path: '/admin/purchase-orders', icon: ClipboardList, permission: 'supplier.manage' },
  { id: 'suppliers', group: 'inventory', path: '/admin/suppliers', icon: Factory, permission: 'supplier.manage' },
  { id: 'locations', group: 'inventory', path: '/admin/locations', icon: MapPin, permission: 'warehouse.manage' },
  { id: 'customers', group: 'people', path: '/admin/customers', icon: Users, permission: 'customer.manage' },
  { id: 'staff', group: 'people', path: '/admin/staff', icon: UserCog, permission: 'staff.manage' },
  { id: 'audit', group: 'system', path: '/admin/audit', icon: ScrollText, permission: 'audit.view' },
];

export const ADMIN_GROUPS: readonly AdminGroup[] = ['sales', 'catalogue', 'inventory', 'people', 'system'];

/** The admin pages this user may open. */
export function allowedAdminNav(user: SessionUser | undefined): AdminNavItem[] {
  return ADMIN_NAV.filter((item) => hasPermission(user, item.permission));
}

