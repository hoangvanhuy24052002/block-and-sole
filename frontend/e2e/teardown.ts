import { clearCatalogueCache, sql } from './helpers';

/**
 * After every run, also a failed one: takes away what the specs may leave in the shop under test. Their staff
 * accounts can no longer sign in, and their product, promo code, brands and categories are not for sale.
 */
export default function teardown() {
  sql(`
    UPDATE app_user u SET status = 'DISABLED', updated_at = now()
    WHERE u.email LIKE 'e2e-%' AND (u.email LIKE '%@blockandsole.test' OR u.email LIKE '%@example.com') AND u.status = 'ACTIVE'
      AND EXISTS (SELECT 1 FROM user_role ur JOIN role r ON r.code = ur.role_code WHERE ur.user_id = u.id AND r.is_staff);
    UPDATE product SET status = 'ARCHIVED', updated_at = now() WHERE slug LIKE 'e2e-%' AND status <> 'ARCHIVED';
    UPDATE coupon SET active = FALSE WHERE code LIKE 'E2E-%';
    UPDATE brand SET active = FALSE WHERE slug LIKE 'e2e-brand-%';
    UPDATE category SET active = FALSE WHERE path LIKE '%/e2e-cat-%';`);
  clearCatalogueCache();
}
