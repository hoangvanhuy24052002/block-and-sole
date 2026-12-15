package com.blockandsole.catalog;

/**
 * Product list sort orders, written in the URL as {@code sort=price-asc}. Best sellers and highest
 * rated arrive with orders (Phase 5) and reviews (Phase 6); until then they are not offered.
 */
public enum ProductSort {
    RECOMMENDED("recommended", "p.featured DESC, p.release_at DESC NULLS LAST, p.id DESC"),
    RELEVANCE("relevance", "rank DESC, p.featured DESC, p.id DESC"),
    NEWEST("newest", "p.release_at DESC NULLS LAST, p.id DESC"),
    PRICE_ASC("price-asc", "d.price ASC, p.id DESC"),
    PRICE_DESC("price-desc", "d.price DESC, p.id DESC"),
    DISCOUNT("discount", "d.discount_percent DESC, d.price ASC, p.id DESC");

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
