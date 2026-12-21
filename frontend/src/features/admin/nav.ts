import {
  BadgePercent, BarChart3, Boxes, CalendarClock, Gift, LayoutDashboard, ClipboardList, Headset, Factory, FolderTree, ImageOff, LayoutTemplate, LifeBuoy, Mail, MailCheck, MapPin, Megaphone, MessageSquareWarning, Package, RotateCcw, ScrollText, Settings, ShoppingBag, Store,
  Tags, Truck, UserCog, Users,
  type LucideIcon,
} from 'lucide-react';
import type { SessionUser } from '@/features/auth/types';
import { hasPermission } from './access';

export { canUseAdmin, hasPermission } from './access';

export type AdminGroup = 'overview' | 'sales' | 'catalogue' | 'inventory' | 'marketing' | 'people' | 'reports' | 'system';
export type AdminPage = 'dashboard' | 'releases' | 'analytics' | 'orders' | 'pickups' | 'returns' | 'support' | 'stores' | 'customers' | 'staff' | 'products' | 'imageIssues' | 'brands' | 'categories' | 'reviews' | 'stock' | 'transfers'
  | 'purchaseOrders' | 'suppliers' | 'locations' | 'coupons' | 'promotions' | 'giftCards' | 'homepage' | 'helpContent' | 'campaigns' | 'subscribers' | 'settings' | 'audit';

export interface AdminNavItem {
  id: AdminPage;
  group: AdminGroup;
  path: string;
  icon: LucideIcon;
  /** Server permission the page needs; the API checks it again on every request. */
  permission: string | readonly string[];
}

/**
 * Admin pages that exist, in sidebar order. Groups from the spec (Sales, Inventory, Marketing, Customers,
 * Reports) appear only once their first page is built (no dead links, D7).
 */
export const ADMIN_NAV: readonly AdminNavItem[] = [
  { id: 'dashboard', group: 'overview', path: '/admin/dashboard', icon: LayoutDashboard, permission: 'analytics.view' },
  { id: 'orders', group: 'sales', path: '/admin/orders', icon: ShoppingBag, permission: 'order.view' },
  { id: 'pickups', group: 'sales', path: '/admin/pickups', icon: Store, permission: 'pickup.manage' },
  { id: 'returns', group: 'sales', path: '/admin/returns', icon: RotateCcw, permission: ['returns.manage', 'returns.receive'] },
  { id: 'support', group: 'sales', path: '/admin/support', icon: Headset, permission: 'support.manage' },
  { id: 'products', group: 'catalogue', path: '/admin/products', icon: Package, permission: 'product.manage' },
  { id: 'releases', group: 'catalogue', path: '/admin/releases', icon: CalendarClock, permission: 'product.manage' },
  { id: 'imageIssues', group: 'catalogue', path: '/admin/image-issues', icon: ImageOff, permission: 'product.manage' },
  { id: 'brands', group: 'catalogue', path: '/admin/brands', icon: Tags, permission: 'product.manage' },
  { id: 'categories', group: 'catalogue', path: '/admin/categories', icon: FolderTree, permission: 'product.manage' },
  { id: 'reviews', group: 'catalogue', path: '/admin/reviews', icon: MessageSquareWarning, permission: 'review.moderate' },
  { id: 'stock', group: 'inventory', path: '/admin/stock', icon: Boxes, permission: 'stock.view' },
  { id: 'transfers', group: 'inventory', path: '/admin/transfers', icon: Truck, permission: 'transfer.manage' },
  { id: 'purchaseOrders', group: 'inventory', path: '/admin/purchase-orders', icon: ClipboardList, permission: 'supplier.manage' },
  { id: 'suppliers', group: 'inventory', path: '/admin/suppliers', icon: Factory, permission: 'supplier.manage' },
  { id: 'locations', group: 'inventory', path: '/admin/locations', icon: MapPin, permission: 'warehouse.manage' },
  { id: 'stores', group: 'inventory', path: '/admin/stores', icon: Store, permission: 'warehouse.manage' },
  { id: 'coupons', group: 'marketing', path: '/admin/coupons', icon: BadgePercent, permission: 'pricing.manage' },
  { id: 'promotions', group: 'marketing', path: '/admin/promotions', icon: Megaphone, permission: 'pricing.manage' },
  { id: 'giftCards', group: 'marketing', path: '/admin/gift-cards', icon: Gift, permission: 'pricing.manage' },
  { id: 'campaigns', group: 'marketing', path: '/admin/campaigns', icon: Mail, permission: 'campaign.manage' },
  { id: 'subscribers', group: 'marketing', path: '/admin/subscribers', icon: MailCheck, permission: 'campaign.manage' },
  { id: 'homepage', group: 'marketing', path: '/admin/homepage', icon: LayoutTemplate, permission: 'content.manage' },
  { id: 'helpContent', group: 'marketing', path: '/admin/help-content', icon: LifeBuoy, permission: 'content.manage' },
  { id: 'customers', group: 'people', path: '/admin/customers', icon: Users, permission: 'customer.manage' },
  { id: 'staff', group: 'people', path: '/admin/staff', icon: UserCog, permission: 'staff.manage' },
  { id: 'analytics', group: 'reports', path: '/admin/analytics', icon: BarChart3, permission: 'analytics.view' },
  { id: 'settings', group: 'system', path: '/admin/settings', icon: Settings, permission: 'settings.manage' },
  { id: 'audit', group: 'system', path: '/admin/audit', icon: ScrollText, permission: 'audit.view' },
];

export const ADMIN_GROUPS: readonly AdminGroup[] = ['overview', 'sales', 'catalogue', 'inventory', 'marketing', 'people', 'reports', 'system'];

/** The admin pages this user may open. */
export function allowedAdminNav(user: SessionUser | undefined): AdminNavItem[] {
  return ADMIN_NAV.filter((item) => (typeof item.permission === 'string' ? [item.permission] : item.permission)
    .some((permission) => hasPermission(user, permission)));
}

