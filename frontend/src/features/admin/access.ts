import type { SessionUser } from '@/features/auth/types';

/**
 * Permissions that open at least one admin page. Kept apart from the sidebar definition (icons) so the
 * storefront's account menu can check it without pulling admin code into the storefront bundle.
 */
export const ADMIN_PAGE_PERMISSIONS: readonly string[] = [
  'order.view', 'pickup.manage', 'returns.manage', 'returns.receive', 'product.manage', 'review.moderate', 'stock.view', 'transfer.manage', 'supplier.manage',
  'warehouse.manage', 'customer.manage', 'staff.manage', 'audit.view', 'pricing.manage', 'content.manage', 'settings.manage', 'analytics.view', 'support.manage',
  'campaign.manage',
];

export function hasPermission(user: SessionUser | undefined, permission: string): boolean {
  return user?.permissions.includes(permission) ?? false;
}

/** True when the user can open at least one admin page (the "Admin" link in the account menu). */
export function canUseAdmin(user: SessionUser | undefined): boolean {
  return ADMIN_PAGE_PERMISSIONS.some((permission) => hasPermission(user, permission));
}
