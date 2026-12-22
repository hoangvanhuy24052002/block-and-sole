-- A colour is for sale only while its brand is turned on (review finding I21, D145). The shop's pages already checked
-- the brand; the bag, checkout and wishlist read this view and did not. Same columns as before.
CREATE OR REPLACE VIEW colourway_listing AS
SELECT c.id, c.product_id, c.style_code, c.name, c.filter_colour, c.position, c.currency, c.regular_price,
       s.active_sale AS sale_price,
       COALESCE(s.active_sale, c.regular_price) AS price,
       CASE WHEN s.active_sale IS NULL THEN 0
            ELSE floor((c.regular_price - s.active_sale) * 100 / c.regular_price)::INT END AS discount_percent,
       COALESCE((SELECT SUM(GREATEST(a.available, 0)) FROM product_variant v
                 JOIN variant_online_availability a ON a.variant_id = v.id
                 WHERE v.colourway_id = c.id AND v.active), 0)::INT AS available,
       pi.id AS primary_image_id
FROM colourway c
CROSS JOIN LATERAL (
    SELECT CASE WHEN c.sale_price IS NOT NULL
                 AND (c.sale_starts_at IS NULL OR c.sale_starts_at <= now())
                 AND (c.sale_ends_at IS NULL OR c.sale_ends_at > now())
           THEN c.sale_price END AS active_sale) s
JOIN product_image pi ON pi.colourway_id = c.id AND pi.is_primary AND pi.deleted_at IS NULL AND pi.status = 'READY'
JOIN product p ON p.id = c.product_id
JOIN brand b ON b.id = p.brand_id AND b.active
WHERE c.active;
