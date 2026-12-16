package com.blockandsole.catalog;

import com.blockandsole.admin.AuditService;
import com.blockandsole.admin.AuditService.Change;
import com.blockandsole.catalog.ProductAdminApi.BulkPriceInput;
import com.blockandsole.catalog.ProductAdminApi.BulkPriceResult;
import com.blockandsole.catalog.ProductAdminApi.BulkPriceRow;
import com.blockandsole.catalog.ProductAdminApi.PriceSet;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Bulk price edit (spec section 14): one price change for every colour of the chosen products, previewed
 * first. Applying is all or nothing: if any colour would break a price rule, nothing changes.
 * Needs {@code pricing.manage}. Each changed colour gets its own audit entry.
 */
@Service
public class BulkPriceService {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private final JdbcClient jdbc;
    private final AuditService audit;
    private final CatalogueCache cache;
    private final Clock clock;

    public BulkPriceService(JdbcClient jdbc, AuditService audit, CatalogueCache cache, Clock clock) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.cache = cache;
        this.clock = clock;
    }

    @Transactional
    public BulkPriceResult run(BulkPriceInput in, long actorId) {
        checkValue(in);
        if (in.saleStartsAt() != null && in.saleEndsAt() != null && !in.saleEndsAt().isAfter(in.saleStartsAt())) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "The sale must end after it starts.");
        }
        List<Long> productIds = in.productIds().stream().distinct().toList();
        String lock = in.apply() ? " FOR UPDATE OF c" : "";
        List<Object[]> colours = jdbc.sql("""
                        SELECT c.id, c.product_id, p.name, c.name, c.style_code, c.regular_price, c.sale_price,
                               c.sale_starts_at, c.sale_ends_at
                        FROM colourway c JOIN product p ON p.id = c.product_id
                        WHERE c.product_id IN (:ids)
                        ORDER BY p.name, p.id, c.position, c.id""" + lock)
                .param("ids", productIds)
                .query((rs, n) -> new Object[] {rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), new PriceSet(rs.getBigDecimal(6), rs.getBigDecimal(7),
                        ProductAdminService.instant(rs, "sale_starts_at"), ProductAdminService.instant(rs, "sale_ends_at"))})
                .list();
        if (colours.isEmpty()) {
            throw ApiException.notFound("Product");
        }
        List<BulkPriceRow> rows = new ArrayList<>();
        for (Object[] c : colours) {
            PriceSet before = (PriceSet) c[5];
            PriceSet after = apply(in, before);
            rows.add(new BulkPriceRow((Long) c[0], (Long) c[1], (String) c[2], (String) c[3], (String) c[4], before, after,
                    error(after)));
        }
        int changed = (int) rows.stream().filter(r -> r.error() == null && !same(r.before(), r.after())).count();
        if (!in.apply()) {
            return new BulkPriceResult(false, changed, rows);
        }
        if (rows.stream().anyMatch(r -> r.error() != null)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED,
                    "Some colours would break a price rule, so nothing was changed. Check the preview.");
        }
        Timestamp now = Timestamp.from(clock.instant());
        for (BulkPriceRow r : rows) {
            if (same(r.before(), r.after())) {
                continue;
            }
            PriceSet a = r.after();
            jdbc.sql("""
                            UPDATE colourway SET regular_price = :regular, sale_price = :sale, sale_starts_at = :start,
                                sale_ends_at = :end, version = version + 1, updated_at = :now
                            WHERE id = :id
                            """)
                    .param("regular", a.regularPrice()).param("sale", a.salePrice())
                    .param("start", a.saleStartsAt() == null ? null : Timestamp.from(a.saleStartsAt()))
                    .param("end", a.saleEndsAt() == null ? null : Timestamp.from(a.saleEndsAt()))
                    .param("now", now).param("id", r.colourwayId()).update();
            audit.record(actorId, new Change("colourway.price", "colourway", r.colourwayId(),
                    "Bulk price change for " + r.productName() + " — " + r.colourName(), r.before(), r.after()));
        }
        cache.evictAll();
        return new BulkPriceResult(true, changed, rows);
    }

    private static void checkValue(BulkPriceInput in) {
        BigDecimal v = in.value();
        String problem = switch (in.mode()) {
            case CLEAR_SALE -> null;
            case PERCENT_OFF -> v == null || v.compareTo(BigDecimal.ONE) < 0 || v.compareTo(BigDecimal.valueOf(90)) > 0
                    ? "Enter a discount from 1 to 90 percent." : null;
            case REGULAR_PERCENT -> v == null || v.compareTo(BigDecimal.valueOf(-90)) < 0 || v.compareTo(HUNDRED) > 0 || v.signum() == 0
                    ? "Enter a change from -90 to 100 percent (not zero)." : null;
            case SALE_PRICE, REGULAR_PRICE -> v == null || v.compareTo(new BigDecimal("0.01")) < 0 ? "Enter a price of at least $0.01." : null;
        };
        if (problem != null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, problem);
        }
    }

    private static PriceSet apply(BulkPriceInput in, PriceSet b) {
        BigDecimal v = in.value();
        return switch (in.mode()) {
            case PERCENT_OFF -> new PriceSet(b.regularPrice(),
                    b.regularPrice().multiply(HUNDRED.subtract(v)).divide(HUNDRED, 2, RoundingMode.HALF_UP),
                    in.saleStartsAt(), in.saleEndsAt());
            case SALE_PRICE -> new PriceSet(b.regularPrice(), v.setScale(2, RoundingMode.HALF_UP), in.saleStartsAt(), in.saleEndsAt());
            case CLEAR_SALE -> new PriceSet(b.regularPrice(), null, null, null);
            case REGULAR_PRICE -> new PriceSet(v.setScale(2, RoundingMode.HALF_UP), b.salePrice(), b.saleStartsAt(), b.saleEndsAt());
            case REGULAR_PERCENT -> new PriceSet(
                    b.regularPrice().multiply(HUNDRED.add(v)).divide(HUNDRED, 2, RoundingMode.HALF_UP),
                    b.salePrice(), b.saleStartsAt(), b.saleEndsAt());
        };
    }

    private static String error(PriceSet a) {
        if (a.regularPrice().signum() <= 0) {
            return "The regular price would be zero.";
        }
        if (a.salePrice() != null && a.salePrice().signum() <= 0) {
            return "The sale price would be zero.";
        }
        if (a.salePrice() != null && a.salePrice().compareTo(a.regularPrice()) >= 0) {
            return "The sale price would not be lower than the regular price.";
        }
        return null;
    }

    private static boolean same(PriceSet a, PriceSet b) {
        return ColourwayAdminService.eq(a.regularPrice(), b.regularPrice()) && ColourwayAdminService.eq(a.salePrice(), b.salePrice())
                && Objects.equals(a.saleStartsAt(), b.saleStartsAt()) && Objects.equals(a.saleEndsAt(), b.saleEndsAt());
    }
}
