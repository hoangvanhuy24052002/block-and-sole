package com.blockandsole.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.blockandsole.IntegrationTest;
import com.blockandsole.catalog.CatalogueFixtures;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

@IntegrationTest
@Import(CatalogueFixtures.class)
class StockServiceTest {

    @Autowired StockService stock;
    @Autowired JdbcClient jdbc;
    @Autowired CatalogueFixtures fx;
    @Autowired org.springframework.transaction.support.TransactionTemplate tx;

    long variantId;

    @BeforeEach
    void setUp() {
        String brandSlug = CatalogueFixtures.unique("brand");
        long brand = fx.brand(brandSlug, "Brand " + brandSlug);
        fx.category("men", "Men");
        long category = fx.category("men/" + CatalogueFixtures.unique("cat"), "Stock test");
        long product = fx.product(CatalogueFixtures.unique("stock"), "Stock Runner", brand, "MEN", category, "x");
        long colour = fx.colourway(product, "Slate", "grey", "120.00", null, 0);
        fx.sizes(colour, 1, 5, 0);
        variantId = jdbc.sql("SELECT id FROM product_variant WHERE colourway_id = :c ORDER BY size_sort LIMIT 1")
                .param("c", colour).query(Long.class).single();
    }

    private static String ref() {
        return "test-" + UUID.randomUUID();
    }

    private int[] levels() {
        return jdbc.sql("SELECT on_hand, reserved FROM inventory WHERE variant_id = :v")
                .param("v", variantId).query((rs, n) -> new int[] {rs.getInt(1), rs.getInt(2)}).single();
    }

    private List<String> reasons() {
        return jdbc.sql("SELECT reason FROM stock_movement WHERE variant_id = :v ORDER BY id")
                .param("v", variantId).query(String.class).list();
    }

    @Test
    void twoCustomersBuyingTheLastPairTogetherGetExactlyOneReservation() throws Exception {
        int buyers = 8;
        ExecutorService pool = Executors.newFixedThreadPool(buyers);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Boolean>> results = new ArrayList<>();
        for (int i = 0; i < buyers; i++) {
            Callable<Boolean> buy = () -> {
                start.await();
                try {
                    stock.reserve(variantId, 1, ref());
                    return true;
                } catch (ApiException e) {
                    assertThat(e.code()).isEqualTo(ErrorCode.OUT_OF_STOCK);
                    return false;
                }
            };
            results.add(pool.submit(buy));
        }
        start.countDown();
        int won = 0;
        for (Future<Boolean> result : results) {
            won += result.get(30, TimeUnit.SECONDS) ? 1 : 0;
        }
        pool.shutdown();

        assertThat(won).isEqualTo(1);
        assertThat(levels()).containsExactly(1, 1);
        assertThat(jdbc.sql("SELECT count(*) FROM stock_reservation WHERE variant_id = :v")
                .param("v", variantId).query(Integer.class).single()).isEqualTo(1);
        assertThat(stock.availableOnline(variantId)).isZero();
    }

    @Test
    void releaseGivesStockBackAndConsumeSellsIt() {
        String first = ref();
        stock.reserve(variantId, 1, first);
        assertThatThrownBy(() -> stock.reserve(variantId, 1, ref()))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.OUT_OF_STOCK));

        assertThat(stock.release(first)).isEqualTo(1);
        assertThat(stock.release(first)).isZero(); // twice changes nothing
        assertThat(levels()).containsExactly(1, 0);

        String second = ref();
        stock.reserve(variantId, 1, second);
        assertThat(stock.consume(second)).isEqualTo(1);
        assertThat(levels()).containsExactly(0, 0);
        assertThat(reasons()).containsExactly("RESERVED", "RELEASED", "RESERVED", "SOLD");
    }

    @Test
    void expiredReservationsAreReleasedOnce() {
        String reference = ref();
        StockService.Reservation r = stock.reserve(variantId, 1, reference);
        assertThat(r.expiresAt()).isAfter(Instant.now().plus(StockService.RESERVATION_TTL).minusSeconds(60));
        stock.expireDue(); // also releases what other tests left behind, so only this pair counts here
        assertThat(levels()).containsExactly(1, 1); // not due yet

        jdbc.sql("UPDATE stock_reservation SET expires_at = :t WHERE id = :id")
                .param("t", Timestamp.from(Instant.now().minusSeconds(1))).param("id", r.id()).update();
        assertThat(stock.expireDue()).isGreaterThanOrEqualTo(1);
        stock.expireDue();
        assertThat(levels()).containsExactly(1, 0);
        assertThat(jdbc.sql("SELECT status FROM stock_reservation WHERE id = :id").param("id", r.id())
                .query(String.class).single()).isEqualTo("EXPIRED");
        // A late payment finds nothing left to sell; Phase 5 then reserves again or refunds.
        assertThat(stock.consume(reference)).isZero();
        assertThat(reasons()).containsExactly("RESERVED", "EXPIRED");
    }

    @Test
    void stockMovementsCannotBeChangedOrDeleted() {
        stock.reserve(variantId, 1, ref());
        assertThatThrownBy(() -> jdbc.sql("UPDATE stock_movement SET on_hand_change = 99 WHERE variant_id = :v")
                .param("v", variantId).update()).hasMessageContaining("append-only");
        assertThatThrownBy(() -> jdbc.sql("DELETE FROM stock_movement WHERE variant_id = :v")
                .param("v", variantId).update()).hasMessageContaining("append-only");
    }

    @Test
    void theDatabaseRefusesToReserveMoreThanIsOnHand() {
        assertThatThrownBy(() -> jdbc.sql("UPDATE inventory SET reserved = on_hand + 1 WHERE variant_id = :v")
                .param("v", variantId).update()).hasMessageContaining("inventory_reserved_within_on_hand");
    }

    @Test
    void aHoldThatRunsOutWhileItsPaymentIsHandledStaysWithThePayment() {
        String reference = ref();
        StockService.Reservation r = stock.reserve(variantId, 1, reference);
        jdbc.sql("UPDATE stock_reservation SET expires_at = :t WHERE id = :id")
                .param("t", Timestamp.from(Instant.now().minusSeconds(1))).param("id", r.id()).update();
        int sold = tx.execute(s -> {
            assertThat(stock.lockActiveUnits(reference)).isEqualTo(1);
            stock.expireDue(); // the job, in its own transaction, in the same moment
            return stock.consume(reference);
        });
        assertThat(sold).isEqualTo(1);
        assertThat(levels()).containsExactly(0, 0);
        assertThat(reasons()).containsExactly("RESERVED", "SOLD");
    }
}
