package com.blockandsole.catalog;

import com.blockandsole.admin.AuditService;
import com.blockandsole.admin.AuditService.Change;
import com.blockandsole.catalog.ProductAdminApi.ColourwayInput;
import com.blockandsole.catalog.ProductAdminApi.SizeRunInput;
import com.blockandsole.catalog.ProductAdminApi.StockInput;
import com.blockandsole.catalog.ProductAdminApi.StockQuantity;
import com.blockandsole.catalog.ProductAdminApi.VariantInput;
import com.blockandsole.catalog.ProductAdminService.Access;
import com.blockandsole.catalog.ProductAdminSupport.ProductRef;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import com.blockandsole.shared.error.Problems.FieldErrorDto;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Colours, sizes and stock of a product (steps 3, 5 and 6 of the add-a-shoe flow).
 * <ul>
 *   <li>Setting a price on a new colour needs {@code product.manage}; changing the price of a saved colour also
 *       needs {@code pricing.manage}. Cost prices are read and written only with {@code cost.view}.</li>
 *   <li>The size-run generator adds every size in a range with a generated SKU.</li>
 *   <li>Stock is set per size and location; each change writes a stock movement (append-only history).</li>
 * </ul>
 * Each method returns the product id, so the controller can answer with the updated product.
 */
@Service
public class ColourwayAdminService {

    record ColourSnapshot(String styleCode, String name, String filterColour, BigDecimal regularPrice,
                          BigDecimal salePrice, Instant saleStartsAt, Instant saleEndsAt, BigDecimal costPrice,
                          boolean active) {
        boolean samePrices(ColourSnapshot o) {
            return eq(regularPrice, o.regularPrice) && eq(salePrice, o.salePrice) && Objects.equals(saleStartsAt, o.saleStartsAt)
                    && Objects.equals(saleEndsAt, o.saleEndsAt);
        }
    }

    private final JdbcClient jdbc;
    private final AuditService audit;
    private final CatalogueCache cache;
    private final SearchTextIndexer indexer;
    private final ProductAdminSupport support;
    private final Clock clock;

    public ColourwayAdminService(JdbcClient jdbc, AuditService audit, CatalogueCache cache, SearchTextIndexer indexer,
                                 ProductAdminSupport support, Clock clock) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.cache = cache;
        this.indexer = indexer;
        this.support = support;
        this.clock = clock;
    }

    // --- colours --------------------------------------------------------------------------------

    @Transactional
    public long create(long productId, ColourwayInput in, Access access, long actorId) {
        ProductRef product = support.lockProduct(productId);
        ColourSnapshot after = snapshot(in, access.costView() ? in.costPrice() : null);
        validate(after, null);
        int position = jdbc.sql("SELECT COALESCE(max(position) + 1, 0) FROM colourway WHERE product_id = :id")
                .param("id", productId).query(Integer.class).single();
        Timestamp now = Timestamp.from(clock.instant());
        long id = jdbc.sql("""
                        INSERT INTO colourway (product_id, style_code, name, filter_colour, regular_price, sale_price,
                            sale_starts_at, sale_ends_at, cost_price, position, active, created_at, updated_at)
                        VALUES (:product, :code, :name, :colour, :regular, :sale, :saleStart, :saleEnd, :cost, :position,
                            :active, :now, :now)
                        RETURNING id
                        """)
                .params(fields(after)).param("product", productId).param("position", position).param("now", now)
                .query(Long.class).single();
        support.guardLive(productId, product.status());
        indexer.refresh(productId);
        audit.record(actorId, new Change("colourway.create", "colourway", id,
                "Added colour " + after.name() + " to " + product.name(), null, after));
        cache.evictAll();
        return productId;
    }

    @Transactional
    public long update(long colourwayId, ColourwayInput in, Access access, long actorId) {
        if (in.version() == null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Some fields are not valid.",
                    List.of(new FieldErrorDto("version", "NotNull", "The version you loaded is required.")));
        }
        ProductRef product = support.lockProductOfColourway(colourwayId);
        ColourSnapshot before = lockColour(colourwayId, in.version());
        ColourSnapshot after = snapshot(in, access.costView() ? in.costPrice() : before.costPrice());
        if (!before.samePrices(after) && !access.pricingManage()) {
            throw new ApiException(ErrorCode.ACCESS_DENIED, "You need the pricing permission to change prices.");
        }
        validate(after, colourwayId);
        jdbc.sql("""
                        UPDATE colourway SET style_code = :code, name = :name, filter_colour = :colour, regular_price = :regular,
                            sale_price = :sale, sale_starts_at = :saleStart, sale_ends_at = :saleEnd, cost_price = :cost,
                            active = :active, version = version + 1, updated_at = :now
                        WHERE id = :id
                        """)
                .params(fields(after)).param("now", Timestamp.from(clock.instant())).param("id", colourwayId).update();
        support.guardLive(product.id(), product.status());
        indexer.refresh(product.id());
        if (!before.equals(after)) {
            audit.record(actorId, new Change("colourway.update", "colourway", colourwayId,
                    "Edited colour " + after.name() + " of " + product.name(), before, after));
        }
        cache.evictAll();
        return product.id();
    }

    /** Deletes a colour whose sizes were never stocked or sold; otherwise it can only be turned off. */
    @Transactional
    public long delete(long colourwayId, long version, long actorId) {
        ProductRef product = support.lockProductOfColourway(colourwayId);
        ColourSnapshot before = lockColour(colourwayId, version);
        List<Long> variants = jdbc.sql("SELECT id FROM product_variant WHERE colourway_id = :id").param("id", colourwayId)
                .query(Long.class).list();
        if (variants.stream().anyMatch(support::variantInUse)) {
            throw new ApiException(ErrorCode.IN_USE, "Sizes of this colour have stock history or orders. Turn the colour off instead.");
        }
        List<String> keys = jdbc.sql("SELECT storage_key FROM product_image WHERE colourway_id = :id AND file_removed_at IS NULL")
                .param("id", colourwayId).query(String.class).list();
        jdbc.sql("DELETE FROM inventory WHERE on_hand = 0 AND reserved = 0 AND variant_id IN (SELECT id FROM product_variant WHERE colourway_id = :id)")
                .param("id", colourwayId).update();
        jdbc.sql("DELETE FROM colourway WHERE id = :id").param("id", colourwayId).update();
        support.guardLive(product.id(), product.status());
        support.deleteFilesAfterCommit(keys);
        indexer.refresh(product.id());
        audit.record(actorId, new Change("colourway.delete", "colourway", colourwayId,
                "Deleted colour " + before.name() + " of " + product.name(), before, null));
        cache.evictAll();
        return product.id();
    }

    // --- sizes ----------------------------------------------------------------------------------

    @Transactional
    public long generateSizes(long colourwayId, SizeRunInput in, long actorId) {
        ProductRef product = support.lockProductOfColourway(colourwayId);
        var colour = jdbc.sql("SELECT style_code, name FROM colourway WHERE id = :id FOR UPDATE")
                .param("id", colourwayId).query((rs, n) -> new String[] {rs.getString(1), rs.getString(2)}).single();
        List<String> sizes = support.sizes(in.sizeSystem());
        if (sizes.isEmpty()) {
            throw invalid("sizeSystem", "Choose a size system from the list.");
        }
        int from = sizes.indexOf(in.from());
        int to = sizes.indexOf(in.to());
        if (from < 0) {
            throw invalid("from", "Choose a size from the list.");
        }
        if (to < 0) {
            throw invalid("to", "Choose a size from the list.");
        }
        if (to < from) {
            throw invalid("to", "The last size must not come before the first size.");
        }
        Set<String> existing = jdbc.sql("SELECT size_label FROM product_variant WHERE colourway_id = :id AND size_system = :s AND width = :w")
                .param("id", colourwayId).param("s", in.sizeSystem()).param("w", in.width())
                .query(String.class).list().stream().collect(Collectors.toSet());
        List<String> added = new ArrayList<>();
        Timestamp now = Timestamp.from(clock.instant());
        for (int i = from; i <= to; i++) {
            String label = sizes.get(i);
            if (existing.contains(label)) {
                continue;
            }
            String sku = support.sku(colour[0], label, in.width());
            boolean skuTaken = jdbc.sql("SELECT EXISTS (SELECT 1 FROM product_variant WHERE sku = :sku)").param("sku", sku)
                    .query(Boolean.class).single();
            if (skuTaken) {
                throw new ApiException(ErrorCode.CONFLICT, "The SKU " + sku + " is already used by another product.");
            }
            jdbc.sql("""
                            INSERT INTO product_variant (colourway_id, sku, size_label, size_system, size_sort, width, weight_grams,
                                created_at, updated_at)
                            VALUES (:colour, :sku, :label, :system, :sort, :width, :weight, :now, :now)
                            """)
                    .param("colour", colourwayId).param("sku", sku).param("label", label).param("system", in.sizeSystem())
                    .param("sort", i + 1).param("width", in.width()).param("weight", in.weightGrams()).param("now", now)
                    .update();
            added.add(label);
        }
        if (added.isEmpty()) {
            throw new ApiException(ErrorCode.CONFLICT, "This colour already has every size in that range.");
        }
        indexer.refresh(product.id());
        audit.record(actorId, new Change("colourway.sizes", "colourway", colourwayId,
                "Added " + added.size() + " size(s) to " + colour[1] + " of " + product.name(), null,
                Map.of("sizeSystem", in.sizeSystem(), "width", in.width(), "sizes", added)));
        cache.evictAll();
        return product.id();
    }

    @Transactional
    public long updateVariant(long variantId, VariantInput in, long actorId) {
        long colourwayId = colourOfVariant(variantId);
        ProductRef product = support.lockProductOfColourway(colourwayId);
        var before = jdbc.sql("SELECT sku, barcode, weight_grams, active, version FROM product_variant WHERE id = :id FOR UPDATE")
                .param("id", variantId)
                .query((rs, n) -> new Object[] {rs.getString(1), rs.getString(2), rs.getObject(3), rs.getBoolean(4), rs.getLong(5)})
                .single();
        if ((long) before[4] != in.version()) {
            throw BrandAdminService.stale();
        }
        String barcode = ProductAdminService.clean(in.barcode());
        if (barcode != null) {
            boolean taken = jdbc.sql("SELECT EXISTS (SELECT 1 FROM product_variant WHERE barcode = :b AND id <> :id)")
                    .param("b", barcode).param("id", variantId).query(Boolean.class).single();
            if (taken) {
                throw invalid("barcode", "Another size already uses this barcode.");
            }
        }
        jdbc.sql("""
                        UPDATE product_variant SET barcode = :barcode, weight_grams = :weight, active = :active,
                            version = version + 1, updated_at = :now
                        WHERE id = :id
                        """)
                .param("barcode", barcode).param("weight", in.weightGrams()).param("active", in.active())
                .param("now", Timestamp.from(clock.instant())).param("id", variantId).update();
        support.guardLive(product.id(), product.status());
        indexer.refresh(product.id());
        Map<String, Object> beforeMap = variantMap(before[1], before[2], (Boolean) before[3]);
        Map<String, Object> afterMap = variantMap(barcode, in.weightGrams(), in.active());
        if (!beforeMap.equals(afterMap)) {
            audit.record(actorId, new Change("variant.update", "variant", variantId, "Edited size " + before[0], beforeMap, afterMap));
        }
        cache.evictAll();
        return product.id();
    }

    @Transactional
    public long deleteVariant(long variantId, long version, long actorId) {
        long colourwayId = colourOfVariant(variantId);
        ProductRef product = support.lockProductOfColourway(colourwayId);
        var row = jdbc.sql("SELECT sku, size_label, size_system, width, version FROM product_variant WHERE id = :id FOR UPDATE")
                .param("id", variantId)
                .query((rs, n) -> new Object[] {rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getLong(5)})
                .single();
        if ((long) row[4] != version) {
            throw BrandAdminService.stale();
        }
        if (support.variantInUse(variantId)) {
            throw new ApiException(ErrorCode.IN_USE, "This size has stock history or orders. Turn it off instead.");
        }
        jdbc.sql("DELETE FROM inventory WHERE variant_id = :id AND on_hand = 0 AND reserved = 0").param("id", variantId).update();
        jdbc.sql("DELETE FROM product_variant WHERE id = :id").param("id", variantId).update();
        support.guardLive(product.id(), product.status());
        indexer.refresh(product.id());
        audit.record(actorId, new Change("variant.delete", "variant", variantId, "Deleted size " + row[0],
                Map.of("sku", row[0], "size", row[1], "sizeSystem", row[2], "width", row[3]), null));
        cache.evictAll();
        return product.id();
    }

    // --- stock ----------------------------------------------------------------------------------

    /**
     * Sets units on hand per size at one location (step 6). Each difference is written to the stock history:
     * the first stock of a size at a location as an opening balance, later changes as adjustments.
     * Zero stock is allowed; the size then shows as sold out.
     */
    @Transactional
    public long setStock(long colourwayId, StockInput in, long actorId) {
        ProductRef product = support.lockProductOfColourway(colourwayId);
        boolean locationOk = jdbc.sql("SELECT EXISTS (SELECT 1 FROM location WHERE id = :id AND active)")
                .param("id", in.locationId()).query(Boolean.class).single();
        if (!locationOk) {
            throw invalid("locationId", "Choose an active location.");
        }
        Map<Long, String> skus = new LinkedHashMap<>();
        jdbc.sql("SELECT id, sku FROM product_variant WHERE colourway_id = :id").param("id", colourwayId)
                .query((rs, n) -> skus.put(rs.getLong(1), rs.getString(2))).list();
        Map<String, Integer> before = new LinkedHashMap<>();
        Map<String, Integer> after = new LinkedHashMap<>();
        List<FieldErrorDto> errors = new ArrayList<>();
        Timestamp now = Timestamp.from(clock.instant());
        for (int index = 0; index < in.quantities().size(); index++) {
            StockQuantity q = in.quantities().get(index);
            String sku = skus.get(q.variantId());
            if (sku == null) {
                errors.add(new FieldErrorDto("quantities[" + index + "]", "NotFound", "This size does not belong to the colour."));
                continue;
            }
            var current = jdbc.sql("SELECT on_hand, reserved FROM inventory WHERE variant_id = :v AND location_id = :l FOR UPDATE")
                    .param("v", q.variantId()).param("l", in.locationId())
                    .query((rs, n) -> new int[] {rs.getInt(1), rs.getInt(2)}).optional();
            int onHand = current.map(c -> c[0]).orElse(0);
            int reserved = current.map(c -> c[1]).orElse(0);
            if (q.onHand() < reserved) {
                errors.add(new FieldErrorDto("quantities[" + index + "]", "BelowReserved",
                        sku + ": " + reserved + " unit(s) are reserved for customers' checkouts, so stock cannot go below that."));
                continue;
            }
            int change = q.onHand() - onHand;
            if (change == 0) {
                continue;
            }
            if (current.isPresent()) {
                jdbc.sql("UPDATE inventory SET on_hand = :q, version = version + 1, updated_at = :now WHERE variant_id = :v AND location_id = :l")
                        .param("q", q.onHand()).param("now", now).param("v", q.variantId()).param("l", in.locationId()).update();
            } else {
                jdbc.sql("INSERT INTO inventory (variant_id, location_id, on_hand, created_at, updated_at) VALUES (:v, :l, :q, :now, :now)")
                        .param("v", q.variantId()).param("l", in.locationId()).param("q", q.onHand()).param("now", now).update();
            }
            jdbc.sql("""
                            INSERT INTO stock_movement (variant_id, location_id, on_hand_change, reason, reference, user_id, created_at)
                            VALUES (:v, :l, :change, :reason, 'admin-product-editor', :user, :now)
                            """)
                    .param("v", q.variantId()).param("l", in.locationId()).param("change", change)
                    .param("reason", current.isPresent() ? "ADJUSTMENT" : "OPENING_BALANCE")
                    .param("user", actorId).param("now", now).update();
            before.put(sku, onHand);
            after.put(sku, q.onHand());
        }
        if (!errors.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Some quantities are not valid.", errors);
        }
        if (!after.isEmpty()) {
            String location = jdbc.sql("SELECT name FROM location WHERE id = :id").param("id", in.locationId())
                    .query(String.class).single();
            audit.record(actorId, new Change("stock.set", "colourway", colourwayId,
                    "Set stock of " + after.size() + " size(s) of " + product.name() + " at " + location,
                    Map.of("locationId", in.locationId(), "onHand", before), Map.of("locationId", in.locationId(), "onHand", after)));
            cache.evictAll();
        }
        return product.id();
    }

    // ---------------------------------------------------------------------------------------------

    private ColourSnapshot lockColour(long colourwayId, long version) {
        var row = jdbc.sql("SELECT * FROM colourway WHERE id = :id FOR UPDATE")
                .param("id", colourwayId)
                .query((rs, n) -> new Object[] {new ColourSnapshot(rs.getString("style_code"), rs.getString("name"),
                        rs.getString("filter_colour"), rs.getBigDecimal("regular_price"), rs.getBigDecimal("sale_price"),
                        ProductAdminService.instant(rs, "sale_starts_at"), ProductAdminService.instant(rs, "sale_ends_at"),
                        rs.getBigDecimal("cost_price"), rs.getBoolean("active")), rs.getLong("version")})
                .optional().orElseThrow(() -> ApiException.notFound("Colour"));
        if ((long) row[1] != version) {
            throw BrandAdminService.stale();
        }
        return (ColourSnapshot) row[0];
    }

    private long colourOfVariant(long variantId) {
        return jdbc.sql("SELECT colourway_id FROM product_variant WHERE id = :id").param("id", variantId)
                .query(Long.class).optional().orElseThrow(() -> ApiException.notFound("Size"));
    }

    private static ColourSnapshot snapshot(ColourwayInput in, BigDecimal cost) {
        return new ColourSnapshot(in.styleCode(), in.name().trim(), in.filterColour(), cents(in.regularPrice()),
                cents(in.salePrice()), in.salePrice() == null ? null : in.saleStartsAt(),
                in.salePrice() == null ? null : in.saleEndsAt(), cents(cost), in.active());
    }

    /** Money with two decimals, so 120 and 120.00 compare equal in snapshots. */
    static BigDecimal cents(BigDecimal value) {
        return value == null ? null : value.setScale(2, java.math.RoundingMode.HALF_UP);
    }

    private void validate(ColourSnapshot s, Long exceptId) {
        List<FieldErrorDto> errors = new ArrayList<>();
        boolean codeTaken = jdbc.sql("SELECT EXISTS (SELECT 1 FROM colourway WHERE style_code = :c AND id IS DISTINCT FROM CAST(:id AS BIGINT))")
                .param("c", s.styleCode()).param("id", exceptId).query(Boolean.class).single();
        if (codeTaken) {
            errors.add(new FieldErrorDto("styleCode", "Taken", "Another colour already uses this style code."));
        }
        if (s.salePrice() != null && s.salePrice().compareTo(s.regularPrice()) >= 0) {
            errors.add(new FieldErrorDto("salePrice", "NotBelowRegular", "The sale price must be lower than the regular price."));
        }
        if (s.saleStartsAt() != null && s.saleEndsAt() != null && !s.saleEndsAt().isAfter(s.saleStartsAt())) {
            errors.add(new FieldErrorDto("saleEndsAt", "BeforeStart", "The sale must end after it starts."));
        }
        if (!errors.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Some fields are not valid.", errors);
        }
    }

    private static Map<String, Object> fields(ColourSnapshot s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("code", s.styleCode());
        m.put("name", s.name());
        m.put("colour", s.filterColour());
        m.put("regular", s.regularPrice());
        m.put("sale", s.salePrice());
        m.put("saleStart", s.saleStartsAt() == null ? null : Timestamp.from(s.saleStartsAt()));
        m.put("saleEnd", s.saleEndsAt() == null ? null : Timestamp.from(s.saleEndsAt()));
        m.put("cost", s.costPrice());
        m.put("active", s.active());
        return m;
    }

    private static Map<String, Object> variantMap(Object barcode, Object weight, boolean active) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("barcode", barcode);
        m.put("weightGrams", weight);
        m.put("active", active);
        return m;
    }

    static boolean eq(BigDecimal a, BigDecimal b) {
        return a == null ? b == null : b != null && a.compareTo(b) == 0;
    }

    private static ApiException invalid(String field, String message) {
        return new ApiException(ErrorCode.VALIDATION_FAILED, "Some fields are not valid.",
                List.of(new FieldErrorDto(field, "Invalid", message)));
    }
}
