package com.blockandsole.catalog;

import com.blockandsole.catalog.ProductAdminApi.SizeSystem;
import com.blockandsole.catalog.PublishRule.Item;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import com.blockandsole.shared.error.Problems.FieldErrorDto;
import com.blockandsole.shared.storage.StorageService;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Rules shared by the admin product services: live-product guard, SKUs, size lists and file clean-up. */
@Component
public class ProductAdminSupport {

    private static final Logger log = LoggerFactory.getLogger(ProductAdminSupport.class);

    /** Sizes that are not in the footwear size chart, smallest first. */
    private static final Map<String, List<String>> FIXED_SIZES = Map.of(
            "CLOTHING", List.of("XS", "S", "M", "L", "XL", "XXL"),
            "CLOTHING_YOUTH", List.of("YS", "YM", "YL", "YXL"),
            "SOCK", List.of("S", "M", "L"),
            "ONE_SIZE", List.of("One size"));

    private static final List<String> SYSTEM_ORDER =
            List.of("US_M", "US_W", "US_Y", "US_C", "CLOTHING", "CLOTHING_YOUTH", "SOCK", "ONE_SIZE");

    private final JdbcClient jdbc;
    private final PublishRule publishRule;
    private final StorageService storage;

    public ProductAdminSupport(JdbcClient jdbc, PublishRule publishRule, StorageService storage) {
        this.jdbc = jdbc;
        this.publishRule = publishRule;
        this.storage = storage;
    }

    /**
     * A product that shoppers can see must keep meeting the publish rules. Call at the end of a change,
     * inside its transaction: the change is rolled back if the live product would break them.
     */
    public void guardLive(long productId, String status) {
        if (!ProductAdminService.LIVE.contains(status)) {
            return;
        }
        List<Item> missing = new java.util.ArrayList<>(publishRule.checklist(productId, false));
        // Any date will do here: one that has just passed must not block other changes.
        if ("COMING_SOON".equals(status) && jdbc.sql("SELECT release_at IS NULL FROM product WHERE id = :id").param("id", productId)
                .query(Boolean.class).single()) {
            missing.add(new Item("release", "details", null, "\"Coming soon\" needs a release date."));
        }
        if (!missing.isEmpty()) {
            throw new ApiException(ErrorCode.PUBLISH_BLOCKED,
                    "This product is live, so it must keep meeting the publish rules. Unpublish it first, or fix the list below.",
                    missing.stream().map(i -> new FieldErrorDto(i.step(), i.key(), i.message())).toList());
        }
    }

    /** The product's id and status, locking the product row so status changes wait for this change. */
    public ProductRef lockProductOfColourway(long colourwayId) {
        return jdbc.sql("""
                        SELECT p.id, p.status, p.name FROM product p JOIN colourway c ON c.product_id = p.id
                        WHERE c.id = :id FOR UPDATE OF p
                        """)
                .param("id", colourwayId)
                .query((rs, n) -> new ProductRef(rs.getLong(1), rs.getString(2), rs.getString(3)))
                .optional().orElseThrow(() -> ApiException.notFound("Colour"));
    }

    public ProductRef lockProduct(long productId) {
        return jdbc.sql("SELECT id, status, name FROM product WHERE id = :id FOR UPDATE")
                .param("id", productId)
                .query((rs, n) -> new ProductRef(rs.getLong(1), rs.getString(2), rs.getString(3)))
                .optional().orElseThrow(() -> ApiException.notFound("Product"));
    }

    public record ProductRef(long id, String status, String name) {
        public boolean live() {
            return ProductAdminService.LIVE.contains(status);
        }
    }

    /** Removes stored files once the transaction that stopped using them has committed. */
    public void deleteFilesAfterCommit(List<String> keys) {
        if (keys.isEmpty()) {
            return;
        }
        List<String> copy = List.copyOf(keys);
        Runnable delete = () -> copy.forEach(key -> {
            try {
                storage.delete(key);
            } catch (RuntimeException e) {
                log.warn("Could not delete stored file {}", key, e);
            }
        });
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    delete.run();
                }
            });
        } else {
            delete.run();
        }
    }

    // --- sizes and SKUs -------------------------------------------------------------------------

    /** Every size system with its sizes in order: footwear from the size chart, clothing and others fixed. */
    public List<SizeSystem> sizeSystems() {
        Map<String, List<String>> bySystem = new LinkedHashMap<>();
        jdbc.sql("SELECT size_system, label FROM size_chart ORDER BY size_system, sort_order")
                .query((rs, n) -> {
                    bySystem.computeIfAbsent(rs.getString(1), k -> new ArrayList<>()).add(rs.getString(2));
                    return null;
                }).list();
        bySystem.putAll(FIXED_SIZES);
        List<SizeSystem> out = new ArrayList<>();
        for (String code : SYSTEM_ORDER) {
            if (bySystem.containsKey(code)) {
                out.add(new SizeSystem(code, List.copyOf(bySystem.get(code))));
            }
        }
        return out;
    }

    /** The sizes of one system, or empty when the system is unknown. */
    public List<String> sizes(String system) {
        return sizeSystems().stream().filter(s -> s.code().equals(system)).findFirst().map(SizeSystem::sizes)
                .orElse(List.of());
    }

    /** SKU from the style code, size and width: {@code LUM-1001-100-7_5}, {@code ...-10-W} for wide. */
    public String sku(String styleCode, String sizeLabel, String width) {
        String size = sizeLabel.toUpperCase(Locale.ROOT).replace('.', '_').replaceAll("[^A-Z0-9_]", "");
        String suffix = switch (width) {
            case "NARROW" -> "-N";
            case "WIDE" -> "-W";
            case "EXTRA_WIDE" -> "-XW";
            default -> "";
        };
        return styleCode + "-" + size + suffix;
    }

    /** A free style code made from {@code base}: {@code BASE-C2}, {@code BASE-C3}, ... */
    public String uniqueStyleCode(String base) {
        String root = base.length() > 34 ? base.substring(0, 34) : base;
        for (int n = 2; ; n++) {
            String candidate = root + "-C" + n;
            boolean taken = jdbc.sql("SELECT EXISTS (SELECT 1 FROM colourway WHERE style_code = :c)")
                    .param("c", candidate).query(Boolean.class).single();
            if (!taken) {
                return candidate;
            }
        }
    }

    /** True when the variant appears in stock history, a reservation or an order: it can then only be turned off. */
    public boolean variantInUse(long variantId) {
        return jdbc.sql("""
                        SELECT EXISTS (SELECT 1 FROM stock_movement WHERE variant_id = :id)
                            OR EXISTS (SELECT 1 FROM stock_reservation WHERE variant_id = :id)
                            OR EXISTS (SELECT 1 FROM order_item o JOIN product_variant v ON v.id = :id
                                       WHERE o.variant_id = v.id OR o.sku = v.sku)
                        """)
                .param("id", variantId).query(Boolean.class).single();
    }
}
