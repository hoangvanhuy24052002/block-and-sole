package com.blockandsole.catalog;

import com.blockandsole.admin.AuditService;
import com.blockandsole.admin.AuditService.Change;
import com.blockandsole.catalog.ProductAdminApi.ImportCounts;
import com.blockandsole.catalog.ProductAdminApi.ImportError;
import com.blockandsole.catalog.ProductAdminApi.ImportResult;
import com.blockandsole.catalog.ProductAdminService.Access;
import com.blockandsole.shared.csv.Csv;
import com.blockandsole.shared.csv.Csv.CsvFormatException;
import com.blockandsole.shared.csv.Csv.Row;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Product CSV export and import (spec section 14). One row per size; product and colour columns repeat.
 * <ul>
 *   <li>Export guards text cells against spreadsheet formula injection (see {@link Csv}). Cost prices are
 *       included only for staff with {@code cost.view}.</li>
 *   <li>Import matches products by slug, colours by style code and sizes by SKU: new ones are created (products
 *       as drafts, never published), existing ones updated. Description, images, stock and status are not part of
 *       the file. It is previewed first with an error per row and cell; nothing is saved while any error remains,
 *       and applying is all or nothing.</li>
 * </ul>
 */
@Service
public class ProductCsvService {

    public static final int MAX_ROWS = 5000;
    public static final int MAX_BYTES = 2 * 1024 * 1024;
    private static final int MAX_ERRORS = 200;
    private static final ZoneId STORE_ZONE = ZoneId.of("America/Toronto");

    static final List<String> COLUMNS = List.of("product_slug", "product_name", "brand_slug", "gender", "age_group",
            "tax_category", "categories", "status", "style_code", "colour_name", "filter_colour", "regular_price",
            "sale_price", "sale_starts_at", "sale_ends_at", "cost_price", "sku", "size_system", "size", "width", "barcode",
            "weight_grams", "on_hand");
    private static final List<String> REQUIRED = List.of("product_slug", "product_name", "brand_slug", "gender",
            "tax_category", "style_code", "colour_name", "filter_colour", "regular_price", "sku", "size_system", "size");

    private static final Pattern SLUG = Pattern.compile(CatalogueAdminApi.SLUG);
    private static final Pattern STYLE = Pattern.compile(ProductAdminApi.STYLE_CODE);
    private static final Pattern COLOUR = Pattern.compile(ProductAdminApi.COLOURS);
    private static final Pattern GENDER = Pattern.compile(ProductAdminApi.GENDERS);
    private static final Pattern AGE = Pattern.compile(ProductAdminApi.AGE_GROUPS);
    private static final Pattern TAX = Pattern.compile(ProductAdminApi.TAX_CATEGORIES);
    private static final Pattern WIDTH = Pattern.compile(ProductAdminApi.WIDTHS);
    private static final Pattern SKU = Pattern.compile("^[A-Z0-9][A-Z0-9_-]{0,59}$");
    private static final Pattern BARCODE = Pattern.compile("^[0-9]{8,14}$");

    private final JdbcClient jdbc;
    private final AuditService audit;
    private final CatalogueCache cache;
    private final SearchTextIndexer indexer;
    private final ProductAdminSupport support;
    private final Clock clock;

    public ProductCsvService(JdbcClient jdbc, AuditService audit, CatalogueCache cache, SearchTextIndexer indexer,
                             ProductAdminSupport support, Clock clock) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.cache = cache;
        this.indexer = indexer;
        this.support = support;
        this.clock = clock;
    }

    // --- export ---------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    public String export(boolean costView) {
        List<String> header = costView ? COLUMNS : COLUMNS.stream().filter(c -> !c.equals("cost_price")).toList();
        StringBuilder out = new StringBuilder("﻿");
        Csv.writeRow(out, header);
        jdbc.sql("""
                        SELECT p.slug, p.name, b.slug AS brand_slug, p.gender, p.age_group, p.tax_category, p.status,
                               (SELECT string_agg(c.path, '|' ORDER BY c.path) FROM product_category pc
                                  JOIN category c ON c.id = pc.category_id WHERE pc.product_id = p.id) AS categories,
                               cw.style_code, cw.name AS colour_name, cw.filter_colour, cw.regular_price, cw.sale_price,
                               cw.sale_starts_at, cw.sale_ends_at, cw.cost_price,
                               v.sku, v.size_system, v.size_label, v.width, v.barcode, v.weight_grams,
                               (SELECT COALESCE(sum(i.on_hand), 0) FROM inventory i WHERE i.variant_id = v.id) AS on_hand
                        FROM product p
                        JOIN brand b ON b.id = p.brand_id
                        LEFT JOIN colourway cw ON cw.product_id = p.id
                        LEFT JOIN product_variant v ON v.colourway_id = cw.id
                        ORDER BY p.slug, cw.position, cw.id, v.size_system, v.size_sort, v.width, v.id
                        """)
                .query((rs, n) -> {
                    List<Object> cells = new ArrayList<>();
                    cells.add(rs.getString("slug"));
                    cells.add(rs.getString("name"));
                    cells.add(rs.getString("brand_slug"));
                    cells.add(rs.getString("gender"));
                    cells.add(rs.getString("age_group"));
                    cells.add(rs.getString("tax_category"));
                    cells.add(rs.getString("categories"));
                    cells.add(rs.getString("status"));
                    cells.add(rs.getString("style_code"));
                    cells.add(rs.getString("colour_name"));
                    cells.add(rs.getString("filter_colour"));
                    cells.add(plain(rs.getBigDecimal("regular_price")));
                    cells.add(plain(rs.getBigDecimal("sale_price")));
                    cells.add(text(ProductAdminService.instant(rs, "sale_starts_at")));
                    cells.add(text(ProductAdminService.instant(rs, "sale_ends_at")));
                    if (costView) {
                        cells.add(plain(rs.getBigDecimal("cost_price")));
                    }
                    cells.add(rs.getString("sku"));
                    cells.add(rs.getString("size_system"));
                    cells.add(rs.getString("size_label"));
                    cells.add(rs.getString("width"));
                    cells.add(rs.getString("barcode"));
                    Object weight = rs.getObject("weight_grams");
                    cells.add(weight == null ? null : weight.toString());
                    cells.add(rs.getString("sku") == null ? null : String.valueOf(rs.getLong("on_hand")));
                    Csv.writeRow(out, cells);
                    return null;
                }).list();
        return out.toString();
    }

    // --- import ---------------------------------------------------------------------------------

    private record ProductLine(int line, String slug, String name, String brandSlug, String gender, String ageGroup,
                               String taxCategory, List<String> categories) {
        boolean sameAs(ProductLine o) {
            return name.equals(o.name) && brandSlug.equals(o.brandSlug) && gender.equals(o.gender)
                    && Objects.equals(ageGroup, o.ageGroup) && taxCategory.equals(o.taxCategory)
                    && (categories.isEmpty() || o.categories.isEmpty() || categories.equals(o.categories));
        }
    }

    private record ColourLine(int line, String productSlug, String styleCode, String name, String filterColour,
                              BigDecimal regularPrice, BigDecimal salePrice, Instant saleStartsAt, Instant saleEndsAt,
                              BigDecimal costPrice) {
        boolean sameAs(ColourLine o) {
            return productSlug.equals(o.productSlug) && name.equals(o.name) && filterColour.equals(o.filterColour)
                    && ColourwayAdminService.eq(regularPrice, o.regularPrice) && ColourwayAdminService.eq(salePrice, o.salePrice)
                    && Objects.equals(saleStartsAt, o.saleStartsAt) && Objects.equals(saleEndsAt, o.saleEndsAt)
                    && ColourwayAdminService.eq(costPrice, o.costPrice);
        }
    }

    private record SizeLine(int line, String styleCode, String sku, String sizeSystem, String size, int sizeSort,
                            String width, String barcode, Integer weightGrams) {
    }

    private record ExistingProduct(long id, String name, String brandSlug, String gender, String ageGroup,
                                   String taxCategory, List<String> categories, String status) {
    }

    private record ExistingColour(long id, String productSlug, String name, String filterColour, BigDecimal regularPrice,
                                  BigDecimal salePrice, Instant saleStartsAt, Instant saleEndsAt, BigDecimal costPrice) {
    }

    private record ExistingSize(long id, String styleCode, String sizeSystem, String size, String width, String barcode,
                                Integer weightGrams) {
    }

    /** Checks the file and, when {@code apply} is true and there are no errors, saves it in one transaction. */
    @Transactional
    public ImportResult importCsv(byte[] bytes, boolean apply, Access access, long actorId) {
        if (bytes.length > MAX_BYTES) {
            throw new ApiException(ErrorCode.PAYLOAD_TOO_LARGE, "The file is larger than 2 MB. Split it into smaller files.");
        }
        List<ImportError> errors = new ArrayList<>();
        List<Row> rows;
        try {
            rows = Csv.parse(decode(bytes));
        } catch (CsvFormatException e) {
            return failed(0, List.of(new ImportError(e.line(), null, e.getMessage())));
        } catch (CharacterCodingException e) {
            return failed(0, List.of(new ImportError(1, null, "Save the file as UTF-8 CSV and try again.")));
        }
        if (rows.isEmpty()) {
            return failed(0, List.of(new ImportError(1, null, "The file is empty.")));
        }
        Map<String, Integer> col = new HashMap<>();
        List<String> header = rows.get(0).cells();
        for (int i = 0; i < header.size(); i++) {
            col.putIfAbsent(header.get(i).trim().toLowerCase(Locale.ROOT), i);
        }
        for (String required : REQUIRED) {
            if (!col.containsKey(required)) {
                errors.add(new ImportError(1, required, "The column \"" + required + "\" is missing."));
            }
        }
        List<Row> data = rows.subList(1, rows.size());
        if (!errors.isEmpty()) {
            return failed(data.size(), errors);
        }
        if (data.isEmpty()) {
            return failed(0, List.of(new ImportError(1, null, "The file has a header but no rows.")));
        }
        if (data.size() > MAX_ROWS) {
            return failed(data.size(), List.of(new ImportError(1, null, "The file has " + data.size()
                    + " rows. The most one import takes is " + MAX_ROWS + ".")));
        }

        Map<String, Long> brands = new HashMap<>();
        jdbc.sql("SELECT slug, id FROM brand").query((rs, n) -> brands.put(rs.getString(1), rs.getLong(2))).list();
        Map<String, Long> categories = new HashMap<>();
        jdbc.sql("SELECT path, id FROM category").query((rs, n) -> categories.put(rs.getString(1), rs.getLong(2))).list();
        Map<String, List<String>> sizeLists = new HashMap<>();
        support.sizeSystems().forEach(s -> sizeLists.put(s.code(), s.sizes()));

        // --- read and check each row ------------------------------------------------------------
        Map<String, ProductLine> products = new LinkedHashMap<>();
        Map<String, ColourLine> colours = new LinkedHashMap<>();
        Map<String, SizeLine> sizes = new LinkedHashMap<>();
        Map<String, Integer> barcodesInFile = new HashMap<>();
        boolean costColumn = col.containsKey("cost_price");
        for (Row row : data) {
            RowReader r = new RowReader(row, col, errors);
            ProductLine product = readProduct(r, brands, categories);
            if (product == null) {
                continue;
            }
            ProductLine first = products.putIfAbsent(product.slug(), product);
            if (first != null && !first.sameAs(product)) {
                r.error("product_slug", "The product details differ from line " + first.line() + " for the same product.");
            } else if (first != null && first.categories().isEmpty() && !product.categories().isEmpty()) {
                products.put(product.slug(), new ProductLine(first.line(), first.slug(), first.name(), first.brandSlug(),
                        first.gender(), first.ageGroup(), first.taxCategory(), product.categories()));
            }
            String styleCode = r.get("style_code");
            if (styleCode.isEmpty()) {
                if (!r.get("sku").isEmpty()) {
                    r.error("style_code", "A size needs a colour: fill in the style code.");
                }
                continue;
            }
            ColourLine colour = readColour(r, product.slug(), styleCode, access, costColumn);
            if (colour == null) {
                continue;
            }
            ColourLine firstColour = colours.putIfAbsent(styleCode, colour);
            if (firstColour != null && !firstColour.sameAs(colour)) {
                r.error("style_code", "The colour details differ from line " + firstColour.line() + " for the same style code.");
            }
            String sku = r.get("sku");
            if (sku.isEmpty()) {
                continue;
            }
            SizeLine size = readSize(r, styleCode, sku, sizeLists);
            if (size == null) {
                continue;
            }
            SizeLine firstSize = sizes.putIfAbsent(sku, size);
            if (firstSize != null) {
                r.error("sku", "This SKU is already on line " + firstSize.line() + ".");
            }
            if (size.barcode() != null) {
                Integer other = barcodesInFile.putIfAbsent(size.barcode(), row.line());
                if (other != null) {
                    r.error("barcode", "This barcode is already on line " + other + ".");
                }
            }
        }

        // --- compare with what is saved ---------------------------------------------------------
        String lock = apply ? " FOR UPDATE" : "";
        Map<String, ExistingProduct> savedProducts = new HashMap<>();
        if (!products.isEmpty()) {
            jdbc.sql("""
                            SELECT p.id, p.slug, p.name, b.slug AS brand_slug, p.gender, p.age_group, p.tax_category, p.status,
                                   (SELECT string_agg(c.path, '|' ORDER BY c.path) FROM product_category pc
                                      JOIN category c ON c.id = pc.category_id WHERE pc.product_id = p.id) AS categories
                            FROM product p JOIN brand b ON b.id = p.brand_id WHERE p.slug IN (:slugs)""" + (apply ? " FOR UPDATE OF p" : ""))
                    .param("slugs", products.keySet())
                    .query((rs, n) -> savedProducts.put(rs.getString("slug"), new ExistingProduct(rs.getLong("id"),
                            rs.getString("name"), rs.getString("brand_slug"), rs.getString("gender"), rs.getString("age_group"),
                            rs.getString("tax_category"), splitCategories(rs.getString("categories")), rs.getString("status"))))
                    .list();
        }
        Map<String, ExistingColour> savedColours = new HashMap<>();
        if (!colours.isEmpty()) {
            jdbc.sql("""
                            SELECT c.*, p.slug AS product_slug FROM colourway c JOIN product p ON p.id = c.product_id
                            WHERE c.style_code IN (:codes)""" + (apply ? " FOR UPDATE OF c" : ""))
                    .param("codes", colours.keySet())
                    .query((rs, n) -> savedColours.put(rs.getString("style_code"), new ExistingColour(rs.getLong("id"),
                            rs.getString("product_slug"), rs.getString("name"), rs.getString("filter_colour"),
                            rs.getBigDecimal("regular_price"), rs.getBigDecimal("sale_price"),
                            ProductAdminService.instant(rs, "sale_starts_at"), ProductAdminService.instant(rs, "sale_ends_at"),
                            rs.getBigDecimal("cost_price"))))
                    .list();
        }
        Map<String, ExistingSize> savedSizes = new HashMap<>();
        if (!sizes.isEmpty()) {
            jdbc.sql("""
                            SELECT v.*, c.style_code FROM product_variant v JOIN colourway c ON c.id = v.colourway_id
                            WHERE v.sku IN (:skus)""" + lock)
                    .param("skus", sizes.keySet())
                    .query((rs, n) -> savedSizes.put(rs.getString("sku"), new ExistingSize(rs.getLong("id"),
                            rs.getString("style_code"), rs.getString("size_system"), rs.getString("size_label"),
                            rs.getString("width"), rs.getString("barcode"), (Integer) rs.getObject("weight_grams"))))
                    .list();
        }
        // Optional columns the file leaves out keep what is saved: a file with only names and prices changes nothing else.
        colours.replaceAll((code, c) -> keepSaved(c, savedColours.get(code), col.keySet(), errors));
        sizes.replaceAll((sku, s) -> keepSaved(s, savedSizes.get(sku), col.keySet()));
        // One colour has each size once, in the file and together with the sizes it has already.
        Map<String, String> sizeOwners = new HashMap<>();
        if (!colours.isEmpty()) {
            jdbc.sql("""
                            SELECT v.sku, c.style_code, v.size_system, v.size_label, v.width FROM product_variant v
                            JOIN colourway c ON c.id = v.colourway_id WHERE c.style_code IN (:codes)""")
                    .param("codes", colours.keySet())
                    .query((rs, n) -> sizeOwners.put(String.join("|", rs.getString("style_code"), rs.getString("size_system"),
                            rs.getString("size_label"), rs.getString("width")), rs.getString("sku"))).list();
        }
        for (SizeLine s : sizes.values()) {
            String owner = sizeOwners.putIfAbsent(String.join("|", s.styleCode(), s.sizeSystem(), s.size(), s.width()), s.sku());
            if (owner != null && !owner.equals(s.sku())) {
                errors.add(new ImportError(s.line(), "size", "This colour already has this size as SKU " + owner + "."));
            }
        }
        Map<String, String> barcodeOwners = new HashMap<>();
        if (!barcodesInFile.isEmpty()) {
            jdbc.sql("SELECT barcode, sku FROM product_variant WHERE barcode IN (:codes)")
                    .param("codes", barcodesInFile.keySet())
                    .query((rs, n) -> barcodeOwners.put(rs.getString(1), rs.getString(2))).list();
        }

        int productsCreated = 0, productsUpdated = 0, coloursCreated = 0, coloursUpdated = 0, sizesCreated = 0, sizesUpdated = 0;
        Set<String> changedProducts = new HashSet<>();
        Set<String> changedColours = new HashSet<>();
        Set<String> changedSizes = new HashSet<>();
        for (ProductLine p : products.values()) {
            ExistingProduct saved = savedProducts.get(p.slug());
            if (saved == null) {
                productsCreated++;
                changedProducts.add(p.slug());
            } else if (!saved.name().equals(p.name()) || !saved.brandSlug().equals(p.brandSlug()) || !saved.gender().equals(p.gender())
                    || !Objects.equals(saved.ageGroup(), p.ageGroup()) || !saved.taxCategory().equals(p.taxCategory())
                    || (!p.categories().isEmpty() && !saved.categories().equals(p.categories()))) {
                productsUpdated++;
                changedProducts.add(p.slug());
            }
        }
        for (ColourLine c : colours.values()) {
            ExistingColour saved = savedColours.get(c.styleCode());
            if (saved == null) {
                coloursCreated++;
                changedColours.add(c.styleCode());
                continue;
            }
            if (!saved.productSlug().equals(c.productSlug())) {
                errors.add(new ImportError(c.line(), "style_code", "This style code belongs to the product \"" + saved.productSlug() + "\"."));
                continue;
            }
            boolean pricesChanged = !ColourwayAdminService.eq(saved.regularPrice(), c.regularPrice())
                    || !ColourwayAdminService.eq(saved.salePrice(), c.salePrice())
                    || !Objects.equals(saved.saleStartsAt(), c.saleStartsAt()) || !Objects.equals(saved.saleEndsAt(), c.saleEndsAt());
            if (pricesChanged && !access.pricingManage()) {
                errors.add(new ImportError(c.line(), "regular_price", "You need the pricing permission to change the prices of saved colours."));
                continue;
            }
            boolean costChanged = c.costPrice() != null && !ColourwayAdminService.eq(saved.costPrice(), c.costPrice());
            if (pricesChanged || costChanged || !saved.name().equals(c.name()) || !saved.filterColour().equals(c.filterColour())) {
                coloursUpdated++;
                changedColours.add(c.styleCode());
            }
        }
        for (SizeLine s : sizes.values()) {
            if (s.barcode() != null) {
                String owner = barcodeOwners.get(s.barcode());
                if (owner != null && !owner.equals(s.sku())) {
                    errors.add(new ImportError(s.line(), "barcode", "The size " + owner + " already uses this barcode."));
                    continue;
                }
            }
            ExistingSize saved = savedSizes.get(s.sku());
            if (saved == null) {
                sizesCreated++;
                changedSizes.add(s.sku());
                continue;
            }
            if (!saved.styleCode().equals(s.styleCode())) {
                errors.add(new ImportError(s.line(), "sku", "This SKU belongs to the colour " + saved.styleCode() + "."));
            } else if (!saved.sizeSystem().equals(s.sizeSystem()) || !saved.size().equals(s.size()) || !saved.width().equals(s.width())) {
                errors.add(new ImportError(s.line(), "size", "The size of a saved SKU cannot change. Use a new SKU instead."));
            } else if (!Objects.equals(saved.barcode(), s.barcode()) || !Objects.equals(saved.weightGrams(), s.weightGrams())) {
                sizesUpdated++;
                changedSizes.add(s.sku());
            }
        }

        errors.sort((a, b) -> a.line() != b.line() ? Integer.compare(a.line(), b.line())
                : String.valueOf(a.column()).compareTo(String.valueOf(b.column())));
        ImportCounts counts = new ImportCounts(productsCreated, productsUpdated, coloursCreated, coloursUpdated, sizesCreated, sizesUpdated);
        if (!errors.isEmpty()) {
            return result(false, data.size(), counts, errors);
        }
        if (!apply) {
            return result(false, data.size(), counts, List.of());
        }

        // --- save --------------------------------------------------------------------------------
        Timestamp now = Timestamp.from(clock.instant());
        Map<String, Long> productIds = new HashMap<>();
        savedProducts.forEach((slug, p) -> productIds.put(slug, p.id()));
        for (ProductLine p : products.values()) {
            if (!changedProducts.contains(p.slug())) {
                continue;
            }
            Long id = productIds.get(p.slug());
            if (id == null) {
                id = jdbc.sql("""
                                INSERT INTO product (slug, name, brand_id, gender, age_group, tax_category, status, created_at, updated_at)
                                VALUES (:slug, :name, :brand, :gender, :age, :tax, 'DRAFT', :now, :now) RETURNING id
                                """)
                        .param("slug", p.slug()).param("name", p.name()).param("brand", brands.get(p.brandSlug()))
                        .param("gender", p.gender()).param("age", p.ageGroup()).param("tax", p.taxCategory()).param("now", now)
                        .query(Long.class).single();
                productIds.put(p.slug(), id);
            } else {
                jdbc.sql("""
                                UPDATE product SET name = :name, brand_id = :brand, gender = :gender, age_group = :age,
                                    tax_category = :tax, version = version + 1, updated_at = :now
                                WHERE id = :id
                                """)
                        .param("name", p.name()).param("brand", brands.get(p.brandSlug())).param("gender", p.gender())
                        .param("age", p.ageGroup()).param("tax", p.taxCategory()).param("now", now).param("id", id).update();
            }
            if (!p.categories().isEmpty()) {
                jdbc.sql("DELETE FROM product_category WHERE product_id = :id").param("id", id).update();
                for (String path : p.categories()) {
                    jdbc.sql("INSERT INTO product_category (product_id, category_id) VALUES (:p, :c)")
                            .param("p", id).param("c", categories.get(path)).update();
                }
            }
        }
        Map<String, Long> colourIds = new HashMap<>();
        savedColours.forEach((code, c) -> colourIds.put(code, c.id()));
        for (ColourLine c : colours.values()) {
            if (!changedColours.contains(c.styleCode())) {
                continue;
            }
            Long id = colourIds.get(c.styleCode());
            long productId = productIds.get(c.productSlug());
            if (id == null) {
                int position = jdbc.sql("SELECT COALESCE(max(position) + 1, 0) FROM colourway WHERE product_id = :id")
                        .param("id", productId).query(Integer.class).single();
                id = jdbc.sql("""
                                INSERT INTO colourway (product_id, style_code, name, filter_colour, regular_price, sale_price,
                                    sale_starts_at, sale_ends_at, cost_price, position, created_at, updated_at)
                                VALUES (:product, :code, :name, :colour, :regular, :sale, :start, :end, :cost, :position, :now, :now)
                                RETURNING id
                                """)
                        .param("product", productId).param("code", c.styleCode()).param("name", c.name())
                        .param("colour", c.filterColour()).param("regular", c.regularPrice()).param("sale", c.salePrice())
                        .param("start", ts(c.saleStartsAt())).param("end", ts(c.saleEndsAt())).param("cost", c.costPrice())
                        .param("position", position).param("now", now)
                        .query(Long.class).single();
                colourIds.put(c.styleCode(), id);
            } else {
                jdbc.sql("""
                                UPDATE colourway SET name = :name, filter_colour = :colour, regular_price = :regular, sale_price = :sale,
                                    sale_starts_at = :start, sale_ends_at = :end, cost_price = COALESCE(:cost, cost_price),
                                    version = version + 1, updated_at = :now
                                WHERE id = :id
                                """)
                        .param("name", c.name()).param("colour", c.filterColour()).param("regular", c.regularPrice())
                        .param("sale", c.salePrice()).param("start", ts(c.saleStartsAt())).param("end", ts(c.saleEndsAt()))
                        .param("cost", c.costPrice()).param("now", now).param("id", id).update();
            }
            changedProducts.add(c.productSlug());
        }
        for (SizeLine s : sizes.values()) {
            if (!changedSizes.contains(s.sku())) {
                continue;
            }
            ExistingSize saved = savedSizes.get(s.sku());
            if (saved == null) {
                jdbc.sql("""
                                INSERT INTO product_variant (colourway_id, sku, size_label, size_system, size_sort, width, barcode,
                                    weight_grams, created_at, updated_at)
                                VALUES (:colour, :sku, :size, :system, :sort, :width, :barcode, :weight, :now, :now)
                                """)
                        .param("colour", colourIds.get(s.styleCode())).param("sku", s.sku()).param("size", s.size())
                        .param("system", s.sizeSystem()).param("sort", s.sizeSort()).param("width", s.width())
                        .param("barcode", s.barcode()).param("weight", s.weightGrams()).param("now", now).update();
            } else {
                jdbc.sql("UPDATE product_variant SET barcode = :barcode, weight_grams = :weight, version = version + 1, updated_at = :now WHERE id = :id")
                        .param("barcode", s.barcode()).param("weight", s.weightGrams()).param("now", now).param("id", saved.id())
                        .update();
            }
            changedProducts.add(colours.get(s.styleCode()).productSlug());
        }
        for (String slug : changedProducts) {
            long id = productIds.get(slug);
            ExistingProduct saved = savedProducts.get(slug);
            if (saved != null) {
                support.guardLive(id, saved.status());
            }
            indexer.refresh(id);
        }
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("rows", data.size());
        summary.put("counts", counts);
        summary.put("products", new TreeSet<>(changedProducts));
        audit.record(actorId, new Change("product.import", "product-import", "csv",
                "Imported a product CSV: " + productsCreated + " new and " + productsUpdated + " changed product(s)", null, summary));
        cache.evictAll();
        return result(true, data.size(), counts, List.of());
    }

    // ---------------------------------------------------------------------------------------------

    private static ColourLine keepSaved(ColourLine c, ExistingColour saved, Set<String> columns, List<ImportError> errors) {
        if (saved == null) {
            return c;
        }
        boolean sale = columns.contains("sale_price");
        BigDecimal price = sale ? c.salePrice() : saved.salePrice();
        // Dates belong to a sale: without one there is nothing to keep.
        Instant start = columns.contains("sale_starts_at") ? c.saleStartsAt() : price == null ? null : saved.saleStartsAt();
        Instant end = columns.contains("sale_ends_at") ? c.saleEndsAt() : price == null ? null : saved.saleEndsAt();
        if (!sale && price != null && price.compareTo(c.regularPrice()) >= 0) {
            errors.add(new ImportError(c.line(), "regular_price", "The saved sale price of " + price
                    + " would not be lower. Add the column sale_price to change it."));
        }
        if (start != null && end != null && !end.isAfter(start)) {
            errors.add(new ImportError(c.line(), "sale_ends_at", "The sale must end after it starts."));
        }
        return new ColourLine(c.line(), c.productSlug(), c.styleCode(), c.name(), c.filterColour(), c.regularPrice(), price,
                start, end, c.costPrice());
    }

    private static SizeLine keepSaved(SizeLine s, ExistingSize saved, Set<String> columns) {
        if (saved == null) {
            return s;
        }
        return new SizeLine(s.line(), s.styleCode(), s.sku(), s.sizeSystem(), s.size(), s.sizeSort(),
                columns.contains("width") ? s.width() : saved.width(),
                columns.contains("barcode") ? s.barcode() : saved.barcode(),
                columns.contains("weight_grams") ? s.weightGrams() : saved.weightGrams());
    }

    private ProductLine readProduct(RowReader r, Map<String, Long> brands, Map<String, Long> categoryPaths) {
        int before = r.errorCount();
        String slug = r.required("product_slug");
        if (!slug.isEmpty() && (slug.length() > 160 || !SLUG.matcher(slug).matches())) {
            r.error("product_slug", "Use lower-case letters, digits and single hyphens.");
        }
        String name = r.required("product_name");
        if (name.length() > 160) {
            r.error("product_name", "Use at most 160 characters.");
        }
        String brand = r.required("brand_slug");
        if (!brand.isEmpty() && !brands.containsKey(brand)) {
            r.error("brand_slug", "No brand has the web address \"" + brand + "\".");
        }
        String gender = r.required("gender").toUpperCase(Locale.ROOT);
        if (!gender.isEmpty() && !GENDER.matcher(gender).matches()) {
            r.error("gender", "Use MEN, WOMEN, UNISEX or KIDS.");
        }
        String age = r.get("age_group").toUpperCase(Locale.ROOT);
        if ("KIDS".equals(gender) && age.isEmpty()) {
            r.error("age_group", "Kids' products need BIG_KIDS, LITTLE_KIDS or INFANT_TODDLER.");
        } else if (!age.isEmpty() && !AGE.matcher(age).matches()) {
            r.error("age_group", "Use BIG_KIDS, LITTLE_KIDS or INFANT_TODDLER.");
        }
        String tax = r.required("tax_category").toUpperCase(Locale.ROOT);
        if (!tax.isEmpty() && !TAX.matcher(tax).matches()) {
            r.error("tax_category", "Use FOOTWEAR_ADULT, FOOTWEAR_CHILD, APPAREL_ADULT, APPAREL_CHILD, ACCESSORY or GIFT_CARD.");
        }
        List<String> categories = splitCategories(r.get("categories"));
        for (String path : categories) {
            if (!categoryPaths.containsKey(path)) {
                r.error("categories", "No category has the path \"" + path + "\".");
            }
        }
        if (r.errorCount() > before) {
            return null;
        }
        return new ProductLine(r.line(), slug, name, brand, gender, "KIDS".equals(gender) ? age : null, tax, categories);
    }

    private ColourLine readColour(RowReader r, String productSlug, String styleCode, Access access, boolean costColumn) {
        int before = r.errorCount();
        if (styleCode.length() > 40 || !STYLE.matcher(styleCode).matches()) {
            r.error("style_code", ProductAdminApi.STYLE_CODE_MESSAGE);
        }
        String name = r.required("colour_name");
        if (name.length() > 120) {
            r.error("colour_name", "Use at most 120 characters.");
        }
        String colour = r.required("filter_colour").toLowerCase(Locale.ROOT);
        if (!colour.isEmpty() && !COLOUR.matcher(colour).matches()) {
            r.error("filter_colour", "Use one of: black, white, grey, beige, brown, red, orange, yellow, green, blue, navy, purple, pink, multi.");
        }
        BigDecimal regular = r.money("regular_price", true);
        BigDecimal sale = r.money("sale_price", false);
        Instant start = r.date("sale_starts_at");
        Instant end = r.date("sale_ends_at");
        BigDecimal cost = null;
        if (costColumn && !r.get("cost_price").isEmpty()) {
            if (!access.costView()) {
                r.error("cost_price", "You do not have permission to set cost prices. Remove this column.");
            } else {
                cost = r.money("cost_price", false);
            }
        }
        if (regular != null && sale != null && sale.compareTo(regular) >= 0) {
            r.error("sale_price", "The sale price must be lower than the regular price.");
        }
        if (sale == null && (start != null || end != null)) {
            r.error("sale_starts_at", "Sale dates need a sale price.");
        }
        if (start != null && end != null && !end.isAfter(start)) {
            r.error("sale_ends_at", "The sale must end after it starts.");
        }
        if (r.errorCount() > before) {
            return null;
        }
        return new ColourLine(r.line(), productSlug, styleCode, name, colour, regular, sale, start, end, cost);
    }

    private SizeLine readSize(RowReader r, String styleCode, String sku, Map<String, List<String>> sizeLists) {
        int before = r.errorCount();
        if (!SKU.matcher(sku).matches()) {
            r.error("sku", "Use capital letters, digits, hyphens and underscores (up to 60).");
        }
        String system = r.required("size_system").toUpperCase(Locale.ROOT);
        String size = r.required("size");
        List<String> list = sizeLists.get(system);
        int sort = -1;
        if (!system.isEmpty() && list == null) {
            r.error("size_system", "Unknown size system. Use " + String.join(", ", sizeLists.keySet().stream().sorted().toList()) + ".");
        } else if (list != null && !size.isEmpty()) {
            sort = list.indexOf(size);
            if (sort < 0) {
                r.error("size", "\"" + size + "\" is not a " + system + " size.");
            }
        }
        String width = r.get("width").isEmpty() ? "STANDARD" : r.get("width").toUpperCase(Locale.ROOT);
        if (!WIDTH.matcher(width).matches()) {
            r.error("width", "Use NARROW, STANDARD, WIDE or EXTRA_WIDE.");
        }
        String barcode = r.get("barcode");
        if (!barcode.isEmpty() && !BARCODE.matcher(barcode).matches()) {
            r.error("barcode", "Use 8 to 14 digits.");
        }
        Integer weight = null;
        String weightText = r.get("weight_grams");
        if (!weightText.isEmpty()) {
            try {
                weight = Integer.valueOf(weightText);
                if (weight < 1 || weight > 20000) {
                    r.error("weight_grams", "Use a whole number of grams from 1 to 20000.");
                }
            } catch (NumberFormatException e) {
                r.error("weight_grams", "Use a whole number of grams.");
            }
        }
        if (r.errorCount() > before) {
            return null;
        }
        return new SizeLine(r.line(), styleCode, sku, system, size, sort + 1, width, barcode.isEmpty() ? null : barcode, weight);
    }

    /** Reads cells of one row by column name and collects errors with the row's line number. */
    private static final class RowReader {
        private final Row row;
        private final Map<String, Integer> col;
        private final List<ImportError> errors;
        private int count;

        RowReader(Row row, Map<String, Integer> col, List<ImportError> errors) {
            this.row = row;
            this.col = col;
            this.errors = errors;
        }

        int line() {
            return row.line();
        }

        String get(String name) {
            Integer i = col.get(name);
            if (i == null || i >= row.cells().size()) {
                return "";
            }
            return Csv.unguard(row.cells().get(i).trim()).trim();
        }

        String required(String name) {
            String value = get(name);
            if (value.isEmpty()) {
                error(name, "This cell is required.");
            }
            return value;
        }

        BigDecimal money(String name, boolean required) {
            String value = required ? required(name) : get(name);
            if (value.isEmpty()) {
                return null;
            }
            try {
                BigDecimal amount = new BigDecimal(value.replace("$", "").replace(",", ""));
                if (amount.scale() > 2 || amount.signum() < 0 || amount.compareTo(new BigDecimal("99999999")) > 0
                        || (amount.signum() == 0 && !"cost_price".equals(name))) {
                    error(name, "Use an amount like 129.99.");
                    return null;
                }
                return amount.setScale(2, RoundingMode.UNNECESSARY);
            } catch (NumberFormatException | ArithmeticException e) {
                error(name, "Use an amount like 129.99.");
                return null;
            }
        }

        Instant date(String name) {
            String value = get(name);
            if (value.isEmpty()) {
                return null;
            }
            try {
                return value.length() == 10 ? LocalDate.parse(value).atStartOfDay(STORE_ZONE).toInstant() : Instant.parse(value);
            } catch (DateTimeParseException e) {
                error(name, "Use a date like 2026-12-26 or a time like 2026-12-26T05:00:00Z.");
                return null;
            }
        }

        void error(String column, String message) {
            errors.add(new ImportError(row.line(), column, message));
            count++;
        }

        int errorCount() {
            return count;
        }
    }

    private static String decode(byte[] bytes) throws CharacterCodingException {
        return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
    }

    private static List<String> splitCategories(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        return Arrays.stream(text.split("\\|")).map(String::trim).filter(s -> !s.isEmpty()).distinct().sorted().toList();
    }

    private static ImportResult failed(int rows, List<ImportError> errors) {
        return result(false, rows, new ImportCounts(0, 0, 0, 0, 0, 0), errors);
    }

    private static ImportResult result(boolean applied, int rows, ImportCounts counts, List<ImportError> errors) {
        boolean truncated = errors.size() > MAX_ERRORS;
        return new ImportResult(applied, rows, counts, truncated ? List.copyOf(errors.subList(0, MAX_ERRORS)) : List.copyOf(errors),
                truncated);
    }

    private static String plain(BigDecimal value) {
        return value == null ? null : value.toPlainString();
    }

    private static String text(Instant instant) {
        return instant == null ? null : instant.toString();
    }

    private static Timestamp ts(Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }
}
