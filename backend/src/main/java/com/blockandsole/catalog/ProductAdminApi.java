package com.blockandsole.catalog;

import com.blockandsole.catalog.PublishRule.Item;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/** Shapes of the admin product API: products, colours, sizes, stock, images, bulk prices and CSV. */
public final class ProductAdminApi {

    static final String STYLE_CODE = "^[A-Z0-9]+(-[A-Z0-9]+)*$";
    static final String STYLE_CODE_MESSAGE = "Use capital letters, digits and single hyphens, for example LUM-1001-100.";
    static final String COLOURS = "^(black|white|grey|beige|brown|red|orange|yellow|green|blue|navy|purple|pink|multi)$";
    static final String GENDERS = "^(MEN|WOMEN|UNISEX|KIDS)$";
    static final String AGE_GROUPS = "^(BIG_KIDS|LITTLE_KIDS|INFANT_TODDLER)$";
    static final String TAX_CATEGORIES = "^(FOOTWEAR_ADULT|FOOTWEAR_CHILD|APPAREL_ADULT|APPAREL_CHILD|ACCESSORY|GIFT_CARD)$";
    static final String WIDTHS = "^(NARROW|STANDARD|WIDE|EXTRA_WIDE)$";
    static final String IMAGE_TYPES = "^(MAIN|FRONT|SIDE|BACK|TOP|LIFESTYLE|GALLERY)$";

    private ProductAdminApi() {
    }

    // --- products -------------------------------------------------------------------------------

    /** One line of the admin product list. Prices span the product's colours; stock is units on hand. */
    public record ProductRow(long id, String slug, String name, long brandId, String brandName, String status,
                             int colourCount, int sizeCount, BigDecimal minPrice, BigDecimal maxPrice, long onHand,
                             String thumbnailUrl, int imageIssues, long version, Instant updatedAt) {
    }

    public record ProductPage(List<ProductRow> items, int page, int pageSize, long total) {
    }

    /**
     * Create (step 1 of the add-a-shoe flow) or update when {@code version} is given. A blank slug is made
     * from the name. Lists and texts left out are saved empty.
     */
    public record ProductInput(
            @NotBlank @Size(max = 160) String name,
            @Size(max = 160) @Pattern(regexp = "^$|" + CatalogueAdminApi.SLUG, message = CatalogueAdminApi.SLUG_MESSAGE) String slug,
            @NotNull Long brandId,
            @NotNull @Pattern(regexp = GENDERS) String gender,
            @Pattern(regexp = AGE_GROUPS) String ageGroup,
            @NotNull @Pattern(regexp = TAX_CATEGORIES) String taxCategory,
            @Size(max = 20) List<@NotNull Long> categoryIds,
            @Size(max = 5000) String description,
            @Size(max = 120) String upperMaterial,
            @Size(max = 40) String material,
            @Size(max = 120) String soleMaterial,
            @Size(max = 80) String closure,
            @Size(max = 120) String cushioning,
            @Size(max = 60) String activity,
            boolean waterproof,
            @Size(max = 300) String fitNote,
            @Size(max = 20) List<@NotBlank @Size(max = 40) String> tags,
            Instant releaseAt,
            @Size(max = 70) String seoTitle,
            @Size(max = 160) String seoDescription,
            boolean featured,
            @PositiveOrZero Long version,
            @jakarta.validation.Valid ProductFr fr) {
    }

    /**
     * The optional French of a product's own text (D112): brand, product and colour names are never translated, and
     * the material and spec values stay as written. Empty fields show the English on French pages.
     */
    public record ProductFr(@Size(max = 5000) String description, @Size(max = 300) String fitNote,
                            @Size(max = 70) String seoTitle, @Size(max = 160) String seoDescription) {
    }

    /** Everything about one product for the editor. {@code costPrice} is shown only with {@code cost.view}. */
    public record AdminProduct(long id, String slug, String name, long brandId, String brandName, boolean brandActive,
                               String gender, String ageGroup, String taxCategory, List<Long> categoryIds,
                               String description, String upperMaterial, String material, String soleMaterial,
                               String closure, String cushioning, String activity, boolean waterproof, String fitNote,
                               List<String> tags, Instant releaseAt, String seoTitle, String seoDescription,
                               boolean featured, String status, Instant publishedAt, List<AdminColourway> colourways,
                               List<Item> checklist, boolean deletable, long version, Instant updatedAt, ProductFr fr) {
    }

    public record StatusInput(@NotNull @Pattern(regexp = "^(DRAFT|COMING_SOON|ACTIVE|DISCONTINUED|ARCHIVED)$") String status,
                              @NotNull @PositiveOrZero Long version) {
    }

    // --- colours --------------------------------------------------------------------------------

    public record AdminColourway(long id, String styleCode, String name, String filterColour, BigDecimal regularPrice,
                                 BigDecimal salePrice, Instant saleStartsAt, Instant saleEndsAt, BigDecimal costPrice,
                                 int position, boolean active, List<AdminImage> images, List<AdminVariant> variants,
                                 long version) {
    }

    /** Create, or update when {@code version} is given. Changing the price of a saved colour needs {@code pricing.manage}. */
    public record ColourwayInput(
            @NotBlank @Size(max = 40) @Pattern(regexp = STYLE_CODE, message = STYLE_CODE_MESSAGE) String styleCode,
            @NotBlank @Size(max = 120) String name,
            @NotNull @Pattern(regexp = COLOURS) String filterColour,
            @NotNull @DecimalMin("0.01") @Digits(integer = 8, fraction = 2) BigDecimal regularPrice,
            @DecimalMin("0.01") @Digits(integer = 8, fraction = 2) BigDecimal salePrice,
            Instant saleStartsAt,
            Instant saleEndsAt,
            @DecimalMin("0.00") @Digits(integer = 8, fraction = 2) BigDecimal costPrice,
            boolean active,
            @PositiveOrZero Long version) {
    }

    // --- sizes and stock ------------------------------------------------------------------------

    public record AdminVariant(long id, String sku, String sizeLabel, String sizeSystem, int sizeSort, String width,
                               String barcode, Integer weightGrams, boolean active, List<StockLevel> stock, long version) {
    }

    public record StockLevel(long locationId, int onHand, int reserved) {
    }

    /** Adds every size from {@code from} to {@code to} (inclusive) that the colour does not have yet. */
    public record SizeRunInput(@NotBlank String sizeSystem, @NotBlank String from, @NotBlank String to,
                               @NotNull @Pattern(regexp = WIDTHS) String width,
                               @Min(1) @Max(20000) Integer weightGrams) {
    }

    public record VariantInput(@Size(max = 32) @Pattern(regexp = "^$|^[0-9]{8,14}$", message = "Use 8 to 14 digits.") String barcode,
                               @Min(1) @Max(20000) Integer weightGrams,
                               boolean active,
                               @NotNull @PositiveOrZero Long version) {
    }

    public record SizeSystem(String code, List<String> sizes) {
    }

    public record Location(long id, String code, String name, String type, boolean shipsOnline) {
    }

    /** Sets units on hand per size at one location. A quantity below what is reserved is refused. */
    public record StockInput(@NotNull Long locationId, @NotEmpty @Size(max = 60) List<@Valid StockQuantity> quantities) {
    }

    /** {@code seenOnHand}: the number that was on screen when the admin typed the new one. */
    public record StockQuantity(@NotNull Long variantId, @NotNull @Min(0) @Max(99999) Integer onHand,
                                @NotNull @Min(0) Integer seenOnHand) {
    }

    // --- images ---------------------------------------------------------------------------------

    public record AdminImage(long id, String type, String url, String thumbnailUrl, String altText, int position,
                             boolean primary, Integer width, Integer height, Long fileSize, String format, String status,
                             String failureReason, String source, String licence, String credit, boolean illustrative,
                             long version) {
    }

    /** Editable image details. Source, licence and credit record where the photo came from (spec section 7). */
    public record ImageInput(@NotNull @Pattern(regexp = IMAGE_TYPES) String imageType,
                             @Size(max = 300) String altText,
                             @Size(max = 300) String source,
                             @Size(max = 300) String licence,
                             @Size(max = 300) String credit,
                             boolean illustrative,
                             @NotNull @PositiveOrZero Long version) {
    }

    public record ImageOrderInput(@NotEmpty @Size(max = 50) List<@NotNull Long> imageIds) {
    }

    public record ImageTransferInput(@NotNull Long colourwayId, @NotNull @Pattern(regexp = "^(COPY|MOVE)$") String mode) {
    }

    /** A colour with something wrong with its images (the missing-images list). */
    public record ImageIssue(long productId, String productName, String productStatus, long colourwayId,
                             String colourName, String styleCode, boolean noPrimary, boolean primaryWithoutAlt,
                             int missingAlt, int failed) {
    }

    public record ImageIssuePage(List<ImageIssue> items, int page, int pageSize, long total) {
    }

    // --- bulk prices ----------------------------------------------------------------------------

    public enum PriceMode { PERCENT_OFF, SALE_PRICE, CLEAR_SALE, REGULAR_PRICE, REGULAR_PERCENT }

    /** Changes the prices of every colour of the chosen products. {@code apply=false} only previews. */
    public record BulkPriceInput(@NotEmpty @Size(max = 100) List<@NotNull Long> productIds,
                                 @NotNull PriceMode mode,
                                 @Digits(integer = 8, fraction = 2) BigDecimal value,
                                 Instant saleStartsAt,
                                 Instant saleEndsAt,
                                 boolean apply) {
    }

    public record PriceSet(BigDecimal regularPrice, BigDecimal salePrice, Instant saleStartsAt, Instant saleEndsAt) {
    }

    public record BulkPriceRow(long colourwayId, long productId, String productName, String colourName, String styleCode,
                               PriceSet before, PriceSet after, String error) {
    }

    public record BulkPriceResult(boolean applied, int changed, List<BulkPriceRow> rows) {
    }

    // --- CSV import -----------------------------------------------------------------------------

    public record ImportError(int line, String column, String message) {
    }

    public record ImportCounts(int productsCreated, int productsUpdated, int coloursCreated, int coloursUpdated,
                               int sizesCreated, int sizesUpdated) {
    }

    /** What an import would do (or did, when {@code applied}). Nothing is saved while there are errors. */
    public record ImportResult(boolean applied, int rows, ImportCounts counts, List<ImportError> errors,
                               boolean errorsTruncated) {
    }
}
