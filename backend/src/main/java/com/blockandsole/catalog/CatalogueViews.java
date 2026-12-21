package com.blockandsole.catalog;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * Read models returned by the catalogue API. Records only, so they serialize the same way to
 * clients and to the Redis cache. Lists are wrapped in records because caches are typed.
 */
public final class CatalogueViews {

    private CatalogueViews() {
    }

    /** Mega menu: departments with the sub-categories that currently have products. */
    public record Navigation(List<NavDepartment> departments, List<BrandLink> featuredBrands) {
    }

    public record NavDepartment(String path, String name, List<NavLink> children) {
    }

    public record NavLink(String path, String name, long productCount) {
    }

    public record BrandLink(String slug, String name) {
    }

    /** Brands A–Z. */
    public record BrandDirectory(List<BrandEntry> brands) {
    }

    /** {@code logoUrl} is set only for brands whose logo we have permission to show. */
    public record BrandEntry(String slug, String name, String description, boolean featured, long productCount,
                             String logoUrl) {
    }

    /** One page of a product list. {@code total} counts products, not colours. */
    public record ProductPage(List<ProductCard> items, long total, int page, int pageSize, Facets facets, ListHeading heading,
                   SearchHints search) {
    }

    public record ListHeading(String title, String description, List<Crumb> breadcrumbs) {
    }

    public record Crumb(String label, String href) {
    }

    /**
     * A product card. The colour shown is the first colour that matches the filters, so a colour filter
     * shows the matching colourway's image (spec section 7).
     */
    public record ProductCard(String slug, String name, String brand, String colourway, String styleCode, int colourCount,
                   BigDecimal price, BigDecimal regularPrice, int discountPercent, String currency, boolean soldOut,
                   boolean comingSoon, boolean isNew, Instant releaseAt, ImageView image, ImageView hoverImage) {
    }

    public record Facets(List<FacetValue> categories, List<FacetValue> brands, List<FacetValue> genders,
              List<SizeFacet> sizes, List<FacetValue> widths, List<FacetValue> colours, List<FacetValue> materials,
              List<FacetValue> activities, List<FacetValue> prices, long onSale, long available) {
    }

    /** {@code value} is what goes in the URL; {@code label} is what people read. */
    public record FacetValue(String value, String label, long count) {
    }

    public record SizeFacet(String system, String label, List<FacetValue> values) {
    }

    /** Search extras: did-you-mean and popular searches when nothing matched. */
    public record SearchHints(String query, String didYouMean, List<String> popular) {
    }

    /** Product page. Stock is not cached: {@link ProductAvailability} is fetched fresh. */
    public record ProductDetail(long id, String slug, String name, String status, BrandLink brand, String gender, String ageGroup,
                     String description, Specs specs, List<String> tags, Instant releaseAt, boolean comingSoon,
                     List<Crumb> breadcrumbs, List<ColourwayView> colourways, String seoTitle, String seoDescription,
                     List<ProductCard> related, String descriptionLang) {
    }

    public record Specs(String upperMaterial, String soleMaterial, String closure, String cushioning, String activity,
             boolean waterproof, String fitNote) {
    }

    public record ColourwayView(String styleCode, String name, String filterColour, BigDecimal price, BigDecimal regularPrice,
                     int discountPercent, String currency, List<ImageView> images, List<VariantView> variants) {
    }

    public record VariantView(String sku, String size, String sizeSystem, String width) {
    }

    /** Live stock per SKU: {@code IN_STOCK}, {@code LOW} (with the real count) or {@code SOLD_OUT}. */
    public record ProductAvailability(List<SkuAvailability> skus) {
    }

    public record SkuAvailability(String sku, String state, Integer remaining) {
    }

    /** Size conversion table for the size guide and the size-system selector. */
    public record SizeChart(List<SizeRow> rows) {
    }

    public record SizeRow(String system, String label, BigDecimal usMen, BigDecimal usWomen, String uk, BigDecimal eu,
               BigDecimal cm) {
    }
}
