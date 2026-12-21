package com.blockandsole.content;

import com.blockandsole.catalog.CatalogueViews.BrandLink;
import com.blockandsole.catalog.CatalogueViews.ProductCard;
import com.blockandsole.catalog.ImageView;
import java.util.List;

/**
 * Homepage data. {@code sections} is the page in order: campaign blocks (HERO, EDITORIAL, BANNER) and the
 * product rails (NEW_ARRIVALS, CATEGORIES, TRENDING, UPCOMING, BRANDS, SALE), whose products are in the lists
 * below; a rail's {@code headline} is its title and {@code body} its intro. REWARDS is the rewards invitation
 * (Phase 12): its headline and body only; the storefront reads the program itself. Newsletter (Phase 15) joins later.
 */
public record HomeContent(List<Section> sections, List<ProductCard> newArrivals, List<ProductCard> trending,
                          List<ProductCard> upcoming, List<ProductCard> sale, List<CategoryTile> categories,
                          List<BrandLink> featuredBrands) {

    /**
     * A campaign block. {@code lang} is "en" when a French page shows this block's English because it has no French
     * yet (D112), so the storefront can mark it {@code lang="en"}; otherwise null. Images are optional: without one the section uses the block-grid composition.
     */
    public record Section(String key, String type, String eyebrow, String headline, String verticalText,
                          String panelTitle, String body, String ctaLabel, String ctaHref, Media primary,
                          Media secondary, String lang) {
    }

    /** A campaign photo with its required credit (for example the Unsplash photographer). */
    public record Media(String url, String srcSet, int width, int height, String alt, String credit, String creditUrl) {
    }

    /** "Shop by category": the image is a real product from that department. */
    public record CategoryTile(String path, String name, long productCount, ImageView image) {
    }
}
