package com.blockandsole.catalog;

/**
 * Product list sort orders, written in the URL as {@code sort=price-asc}. Best sellers count units in paid
 * orders of the last 90 days; highest rated uses published reviews (unrated products last).
 */
public enum ProductSort {
    RECOMMENDED("recommended", "p.featured DESC, p.release_at DESC NULLS LAST, p.id DESC"),
    RELEVANCE("relevance", "rank DESC, p.featured DESC, p.id DESC"),
    NEWEST("newest", "p.release_at DESC NULLS LAST, p.id DESC"),
    PRICE_ASC("price-asc", "d.price ASC, p.id DESC"),
    PRICE_DESC("price-desc", "d.price DESC, p.id DESC"),
    DISCOUNT("discount", "d.discount_percent DESC, d.price ASC, p.id DESC"),
    BEST_SELLERS("best-sellers", """
            (SELECT COALESCE(SUM(oi.quantity), 0) FROM order_item oi
             JOIN customer_order o ON o.id = oi.order_id AND o.paid_at > now() - INTERVAL '90 days'
                  AND o.status NOT IN ('CANCELLED', 'EXPIRED')
             JOIN product_variant v ON v.id = oi.variant_id JOIN colourway c ON c.id = v.colourway_id
             WHERE c.product_id = p.id) DESC, p.featured DESC, p.id DESC"""),
    TOP_RATED("top-rated", """
            (SELECT AVG(r.rating) FROM product_review r WHERE r.product_id = p.id AND r.status = 'PUBLISHED') DESC NULLS LAST,
            (SELECT COUNT(*) FROM product_review r WHERE r.product_id = p.id AND r.status = 'PUBLISHED') DESC, p.id DESC""");

    private final String param;
    /** Fixed SQL, never built from input. */
    private final String orderBy;

    ProductSort(String param, String orderBy) {
        this.param = param;
        this.orderBy = orderBy;
    }

    public String param() {
        return param;
    }

    String orderBy() {
        return orderBy;
    }

    static ProductSort parse(String raw, boolean hasQuery, ProductFilter.Errors errors) {
        if (raw == null) {
            return hasQuery ? RELEVANCE : RECOMMENDED;
        }
        for (ProductSort s : values()) {
            if (s.param.equals(raw)) {
                if (s == RELEVANCE && !hasQuery) {
                    return RECOMMENDED;
                }
                return s;
            }
        }
        errors.add("sort", "Unknown sort.");
        return RECOMMENDED;
    }
}
