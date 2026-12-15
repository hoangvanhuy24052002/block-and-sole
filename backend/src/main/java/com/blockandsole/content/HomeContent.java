package com.blockandsole.content;

import com.blockandsole.catalog.CatalogueViews.BrandLink;
import com.blockandsole.catalog.CatalogueViews.ProductCard;
import com.blockandsole.catalog.ImageView;
import java.util.List;

/**
 * Homepage data. Campaign sections are edited in admin (Phase 10); product rails come from the live
 * catalogue. Best sellers (real orders, Phase 5), rewards (Phase 12) and newsletter (Phase 15) join later.
 */
public record HomeContent(List<Section> sections, List<ProductCard> newArrivals, List<ProductCard> trending,
                          List<ProductCard> upcoming, List<ProductCard> sale, List<CategoryTile> categories,
                          List<BrandLink> featuredBrands) {

    /** A campaign block. Images are optional: without one the section uses the block-grid composition. */
    public record Section(String key, String type, String eyebrow, String headline, String verticalText,
                          String panelTitle, String body, String ctaLabel, String ctaHref, Media primary,
                          Media secondary) {
    }

    /** A campaign photo with its required credit (for example the Unsplash photographer). */
    public record Media(String url, String srcSet, int width, int height, String alt, String credit, String creditUrl) {
    }

    /** "Shop by category": the image is a real product from that department. */
    public record CategoryTile(String path, String name, long productCount, ImageView image) {
    }
}
