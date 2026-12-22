package com.blockandsole.inventory;

import static com.blockandsole.auth.AuthTestSupport.newEmail;
import static com.blockandsole.catalog.CatalogueFixtures.unique;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.blockandsole.Browser;
import com.blockandsole.IntegrationTest;
import com.blockandsole.auth.AuthTestSupport;
import com.blockandsole.catalog.CatalogueFixtures;
import com.blockandsole.inventory.InventoryAdminApi.LineInput;
import com.blockandsole.inventory.InventoryAdminApi.TransferInput;
import com.blockandsole.shared.error.ApiException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Phase 8: stock adjustments, alerts, transfers, suppliers, purchase orders, cost visibility and permissions. */
@IntegrationTest
@Import(CatalogueFixtures.class)
class InventoryAdminTest {

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired ObjectMapper json;
    @Autowired CatalogueFixtures fx;
    @Autowired TransferService transfers;

    Browser admin;
    long adminId;
    long warehouse;
    long store;
    long productId;
    String productName;
    long size9;
    long size10;

    @BeforeEach
    void setUp() throws Exception {
        admin = new Browser(mvc);
        adminId = AuthTestSupport.signInStaff(admin, jdbc, newEmail(), "ADMIN");
        warehouse = location("WAREHOUSE");
        store = location("STORE");
        productName = unique("Inventory Runner");
        productId = fx.product(unique("inv"), productName, fx.brand(unique("inv-brand"), unique("Inv Brand")), "MEN",
                fx.category(unique("inv-cat"), "Inventory shoes"), "A test shoe.");
        long colour = fx.colourway(productId, "Black", "black", "120.00", null, 0);
        jdbc.sql("UPDATE colourway SET cost_price = 50 WHERE id = :id").param("id", colour).update();
        jdbc.sql("UPDATE product SET status = 'ACTIVE', published_at = now() WHERE id = :id").param("id", productId).update();
        size9 = variant(colour, "9", 1);
        size10 = variant(colour, "10", 2);
        stock(size9, warehouse, 10);
        stock(size10, warehouse, 2);
    }

    @AfterEach
    void resetThreshold() {
        jdbc.sql("UPDATE setting SET value = '5' WHERE setting_key = 'inventory.low-stock-threshold'").update();
    }

    // --- helpers --------------------------------------------------------------------------------

    private long location(String type) {
        return jdbc.sql("INSERT INTO location (code, name, type, ships_online) VALUES (:code, :name, :type, FALSE) RETURNING id")
                .param("code", unique("LOC").toUpperCase().replace("_", "-")).param("name", unique("Place"))
                .param("type", type).query(Long.class).single();
    }

    private long variant(long colour, String size, int sort) {
        return jdbc.sql("""
                        INSERT INTO product_variant (colourway_id, sku, size_label, size_system, size_sort)
                        VALUES (:c, :sku, :size, 'US_M', :sort) RETURNING id
                        """)
                .param("c", colour).param("sku", unique("INV").toUpperCase()).param("size", size).param("sort", sort)
                .query(Long.class).single();
    }

    private void stock(long variant, long location, int onHand) {
        jdbc.sql("INSERT INTO inventory (variant_id, location_id, on_hand) VALUES (:v, :l, :q)")
                .param("v", variant).param("l", location).param("q", onHand).update();
    }

    private int[] level(long variant, long location) {
        return jdbc.sql("SELECT on_hand, reserved FROM inventory WHERE variant_id = :v AND location_id = :l")
                .param("v", variant).param("l", location).query((rs, n) -> new int[] {rs.getInt(1), rs.getInt(2)})
                .optional().orElse(new int[] {0, 0});
    }

    private long movements(long variant, String reason) {
        return jdbc.sql("SELECT count(*) FROM stock_movement WHERE variant_id = :v AND reason = :r")
                .param("v", variant).param("r", reason).query(Long.class).single();
    }

    private ResultActions send(Browser who, MockHttpServletRequestBuilder request, String body) throws Exception {
        return who.perform(request.contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private JsonNode read(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private Browser staff(String role) throws Exception {
        Browser b = new Browser(mvc);
        AuthTestSupport.signInStaff(b, jdbc, newEmail(), role);
        return b;
    }

    private String adjust(long variant, long location, String mode, int quantity) {
        return """
                {"variantId":%d,"locationId":%d,"mode":"%s","quantity":%d,"reason":"COUNT","note":"Cycle count"}"""
                .formatted(variant, location, mode, quantity);
    }

    // --- stock ----------------------------------------------------------------------------------

    @Test
    void adjustmentWritesAMovementAndAnAuditEntryAndNeverGoesBelowReserved() throws Exception {
        JsonNode row = read(send(admin, post("/api/v1/admin/inventory/adjustments"), adjust(size9, warehouse, "SET", 7))
                .andExpect(status().isOk()));
        assertThat(row.get("onHand").asInt()).isEqualTo(7);
        assertThat(level(size9, warehouse)[0]).isEqualTo(7);
        Integer change = jdbc.sql("""
                        SELECT on_hand_change FROM stock_movement WHERE variant_id = :v AND reason = 'ADJUSTMENT'
                          AND adjustment_reason = 'COUNT' AND note = 'Cycle count' AND user_id = :u
                        """).param("v", size9).param("u", adminId).query(Integer.class).single();
        assertThat(change).isEqualTo(-3);
        assertThat(jdbc.sql("SELECT count(*) FROM audit_log WHERE action = 'stock.adjust' AND entity_id = :e")
                .param("e", String.valueOf(size9)).query(Long.class).single()).isEqualTo(1);

        // Three units are held by checkouts: only four of the seven can go.
        jdbc.sql("UPDATE inventory SET reserved = 3 WHERE variant_id = :v AND location_id = :l")
                .param("v", size9).param("l", warehouse).update();
        send(admin, post("/api/v1/admin/inventory/adjustments"), adjust(size9, warehouse, "REMOVE", 5))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("quantity"));
        assertThat(level(size9, warehouse)[0]).isEqualTo(7);
        send(admin, post("/api/v1/admin/inventory/adjustments"), adjust(size9, warehouse, "REMOVE", 4))
                .andExpect(status().isOk()).andExpect(jsonPath("$.available").value(0));

        // Adding to a location that had no row creates it.
        send(admin, post("/api/v1/admin/inventory/adjustments"), adjust(size10, store, "ADD", 4))
                .andExpect(status().isOk());
        assertThat(level(size10, store)[0]).isEqualTo(4);

        // History shows the newest first, with the person's name.
        send(admin, get("/api/v1/admin/inventory/movements").param("variantId", String.valueOf(size9)), "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].onHandChange").value(-4))
                .andExpect(jsonPath("$.items[0].adjustmentReason").value("COUNT"))
                .andExpect(jsonPath("$.items[0].userName").isNotEmpty());
    }

    @Test
    void lowAndOutOfStockFollowTheStoreWideSetting() throws Exception {
        // Size 9 has 10 units, size 10 has 2: with the default threshold of 5 only size 10 is low.
        JsonNode low = read(admin.perform(get("/api/v1/admin/inventory").param("q", productName).param("status", "LOW")));
        assertThat(low.get("total").asInt()).isEqualTo(1);
        assertThat(low.get("items").get(0).get("variantId").asLong()).isEqualTo(size10);

        jdbc.sql("UPDATE setting SET value = '10' WHERE setting_key = 'inventory.low-stock-threshold'").update();
        low = read(admin.perform(get("/api/v1/admin/inventory").param("q", productName).param("status", "LOW")));
        assertThat(low.get("total").asInt()).isEqualTo(2);

        jdbc.sql("UPDATE inventory SET reserved = 2 WHERE variant_id = :v").param("v", size10).update();
        JsonNode out = read(admin.perform(get("/api/v1/admin/inventory").param("q", productName).param("status", "OUT")));
        assertThat(out.get("total").asInt()).isEqualTo(1);
        assertThat(out.get("items").get(0).get("status").asString()).isEqualTo("OUT");

        // A discontinued product stops raising alerts.
        jdbc.sql("UPDATE product SET status = 'DISCONTINUED' WHERE id = :id").param("id", productId).update();
        out = read(admin.perform(get("/api/v1/admin/inventory").param("q", productName).param("status", "OUT")));
        assertThat(out.get("total").asInt()).isZero();
        admin.perform(get("/api/v1/admin/inventory/alerts")).andExpect(status().isOk())
                .andExpect(jsonPath("$.threshold").value(10));
    }

    @Test
    void stockValueAndPurchaseCostsAreOnlyForCostAccess() throws Exception {
        admin.perform(get("/api/v1/admin/inventory/report")).andExpect(status().isOk())
                .andExpect(jsonPath("$.costVisible").value(true))
                .andExpect(jsonPath("$.stockValue").isNumber());
        Browser manager = staff("INVENTORY_MANAGER");
        manager.perform(get("/api/v1/admin/inventory/report")).andExpect(status().isOk())
                .andExpect(jsonPath("$.costVisible").value(false))
                .andExpect(jsonPath("$.stockValue").doesNotExist());

        long supplier = read(send(admin, post("/api/v1/admin/suppliers"), supplierJson(unique("Cost Supplier"))))
                .get("id").asLong();
        String po = poJson(supplier, warehouse, "[{\"variantId\":%d,\"quantity\":6,\"unitCost\":42.50}]".formatted(size9), null);
        JsonNode created = read(send(admin, post("/api/v1/admin/purchase-orders"), po).andExpect(status().isCreated()));
        assertThat(created.get("totalCost").decimalValue()).isEqualByComparingTo("255.00");
        long id = created.get("id").asLong();

        JsonNode seen = read(manager.perform(get("/api/v1/admin/purchase-orders/" + id)));
        assertThat(seen.get("costVisible").asBoolean()).isFalse();
        assertThat(seen.get("lines").get(0).has("unitCost")).isFalse();
        assertThat(seen.has("totalCost")).isFalse();

        // A manager's edit sends no costs and keeps the saved one; a cost they send is ignored.
        String edit = poJson(supplier, warehouse,
                "[{\"variantId\":%d,\"quantity\":8,\"unitCost\":1.00}]".formatted(size9), seen.get("version").asLong());
        send(manager, put("/api/v1/admin/purchase-orders/" + id), edit).andExpect(status().isOk());
        assertThat(jdbc.sql("SELECT unit_cost FROM purchase_order_line WHERE purchase_order_id = :id").param("id", id)
                .query(java.math.BigDecimal.class).single()).isEqualByComparingTo("42.50");

        // The PDF prints costs only for cost access.
        byte[] pdf = admin.perform(get("/api/v1/admin/purchase-orders/" + id + "/pdf")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(new String(pdf, 0, 5, StandardCharsets.US_ASCII)).isEqualTo("%PDF-");
        assertThat(text(pdf)).contains("$42.50");
        assertThat(text(manager.perform(get("/api/v1/admin/purchase-orders/" + id + "/pdf")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray())).doesNotContain("$42.50").contains("PURCHASE ORDER");
    }

    private static String text(byte[] pdf) throws Exception {
        try (var doc = org.apache.pdfbox.Loader.loadPDF(pdf)) {
            return new org.apache.pdfbox.text.PDFTextStripper().getText(doc);
        }
    }

    // --- transfers ------------------------------------------------------------------------------

    @Test
    void aTransferIsInTransitBetweenSendingAndReceivingAndRecordsAShortfall() throws Exception {
        String body = """
                {"fromLocationId":%d,"toLocationId":%d,"note":"Restock Queen St","lines":[
                 {"variantId":%d,"quantity":4},{"variantId":%d,"quantity":2}]}""".formatted(warehouse, store, size9, size10);
        JsonNode draft = read(send(admin, post("/api/v1/admin/transfers"), body).andExpect(status().isCreated()));
        long id = draft.get("id").asLong();
        assertThat(draft.get("number").asString()).startsWith("TR-");
        assertThat(draft.get("status").asString()).isEqualTo("DRAFT");
        assertThat(level(size9, warehouse)[0]).isEqualTo(10);

        JsonNode sent = read(send(admin, post("/api/v1/admin/transfers/" + id + "/send"),
                "{\"version\":" + draft.get("version").asLong() + "}").andExpect(status().isOk()));
        assertThat(sent.get("status").asString()).isEqualTo("IN_TRANSIT");
        // In transit: gone from the warehouse, not yet at the store.
        assertThat(level(size9, warehouse)[0]).isEqualTo(6);
        assertThat(level(size10, warehouse)[0]).isZero();
        assertThat(level(size9, store)[0]).isZero();
        assertThat(movements(size9, "TRANSFER_OUT")).isEqualTo(1);

        // A sent transfer cannot be edited.
        send(admin, put("/api/v1/admin/transfers/" + id), body.replace("]}", "],\"version\":" + sent.get("version").asLong() + "}"))
                .andExpect(status().isConflict());

        long line9 = 0;
        long line10 = 0;
        for (JsonNode line : sent.get("lines")) {
            if (line.get("variantId").asLong() == size9) {
                line9 = line.get("id").asLong();
            } else {
                line10 = line.get("id").asLong();
            }
        }
        send(admin, post("/api/v1/admin/transfers/" + id + "/receive"), """
                {"lines":[{"lineId":%d,"quantity":5},{"lineId":%d,"quantity":2}],"version":%d}"""
                .formatted(line9, line10, sent.get("version").asLong()))
                .andExpect(status().isBadRequest());
        JsonNode received = read(send(admin, post("/api/v1/admin/transfers/" + id + "/receive"), """
                {"lines":[{"lineId":%d,"quantity":3},{"lineId":%d,"quantity":2}],"version":%d}"""
                .formatted(line9, line10, sent.get("version").asLong())).andExpect(status().isOk()));
        assertThat(received.get("status").asString()).isEqualTo("RECEIVED");
        assertThat(level(size9, store)[0]).isEqualTo(3);
        assertThat(level(size10, store)[0]).isEqualTo(2);
        assertThat(jdbc.sql("SELECT received_quantity FROM stock_transfer_line WHERE id = :id").param("id", line9)
                .query(Integer.class).single()).isEqualTo(3);
        assertThat(jdbc.sql("SELECT summary FROM audit_log WHERE action = 'transfer.receive' AND entity_id = :e")
                .param("e", String.valueOf(id)).query(String.class).single()).contains("1 unit(s) short");
    }

    @Test
    void cancellingATransferInTransitPutsTheUnitsBack() throws Exception {
        JsonNode draft = read(send(admin, post("/api/v1/admin/transfers"), """
                {"fromLocationId":%d,"toLocationId":%d,"lines":[{"variantId":%d,"quantity":4}]}"""
                .formatted(warehouse, store, size9)).andExpect(status().isCreated()));
        long id = draft.get("id").asLong();
        JsonNode sent = read(send(admin, post("/api/v1/admin/transfers/" + id + "/send"),
                "{\"version\":" + draft.get("version").asLong() + "}"));
        assertThat(level(size9, warehouse)[0]).isEqualTo(6);
        send(admin, post("/api/v1/admin/transfers/" + id + "/cancel"), "{\"version\":" + sent.get("version").asLong() + "}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"));
        assertThat(level(size9, warehouse)[0]).isEqualTo(10);
    }

    @Test
    void sendingNeedsEnoughAvailableAndMovesNothingOtherwise() throws Exception {
        jdbc.sql("UPDATE inventory SET reserved = 8 WHERE variant_id = :v AND location_id = :l")
                .param("v", size9).param("l", warehouse).update();
        JsonNode draft = read(send(admin, post("/api/v1/admin/transfers"), """
                {"fromLocationId":%d,"toLocationId":%d,"lines":[{"variantId":%d,"quantity":2},{"variantId":%d,"quantity":3}]}"""
                .formatted(warehouse, store, size10, size9)).andExpect(status().isCreated()));
        send(admin, post("/api/v1/admin/transfers/" + draft.get("id").asLong() + "/send"),
                "{\"version\":" + draft.get("version").asLong() + "}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("OUT_OF_STOCK"));
        // Size 10 had enough, but nothing moved because size 9 did not.
        assertThat(level(size10, warehouse)[0]).isEqualTo(2);
        assertThat(movements(size10, "TRANSFER_OUT")).isZero();
    }

    @Test
    void twoTransfersSentAtOnceCannotOversell() throws Exception {
        // 10 units: two transfers of 7 each; only one can leave.
        long a = transfers.create(new TransferInput(warehouse, store, null, List.of(new LineInput(size9, 7)), null), adminId);
        long b = transfers.create(new TransferInput(warehouse, store, null, List.of(new LineInput(size9, 7)), null), adminId);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Boolean>> results = new ArrayList<>();
        for (long id : new long[] {a, b}) {
            results.add(pool.submit(() -> {
                start.await();
                try {
                    transfers.send(id, 0, adminId);
                    return true;
                } catch (ApiException e) {
                    return false;
                }
            }));
        }
        start.countDown();
        int ok = 0;
        for (Future<Boolean> r : results) {
            ok += r.get(30, TimeUnit.SECONDS) ? 1 : 0;
        }
        pool.shutdown();
        assertThat(ok).isEqualTo(1);
        assertThat(level(size9, warehouse)[0]).isEqualTo(3);
    }

    // --- suppliers and purchase orders ----------------------------------------------------------

    private static String supplierJson(String name) {
        return """
                {"name":"%s","contactName":"Pat Supplier","email":"orders@example.com","phone":"416-555-0100",
                 "leadTimeDays":14,"active":true}""".formatted(name);
    }

    private static String poJson(long supplier, long location, String lines, Long version) {
        return """
                {"supplierId":%d,"locationId":%d,"expectedOn":"2027-01-15","note":"Spring restock","lines":%s,"version":%s}"""
                .formatted(supplier, location, lines, version);
    }

    @Test
    void aPurchaseOrderIsSentThenPartlyThenFullyReceived() throws Exception {
        Browser manager = staff("INVENTORY_MANAGER");
        JsonNode supplier = read(send(manager, post("/api/v1/admin/suppliers"), supplierJson(unique("Maple Footwear Co")))
                .andExpect(status().isCreated()));
        long supplierId = supplier.get("id").asLong();
        send(manager, post("/api/v1/admin/suppliers"), supplierJson(supplier.get("name").asString().toUpperCase()))
                .andExpect(status().isBadRequest());

        JsonNode po = read(send(manager, post("/api/v1/admin/purchase-orders"), poJson(supplierId, store,
                "[{\"variantId\":%d,\"quantity\":6},{\"variantId\":%d,\"quantity\":4}]".formatted(size9, size10), null))
                .andExpect(status().isCreated()));
        long id = po.get("id").asLong();
        assertThat(po.get("number").asString()).startsWith("PO-");

        // Cannot receive a draft.
        send(manager, post("/api/v1/admin/purchase-orders/" + id + "/receive"),
                "{\"lines\":[{\"lineId\":%d,\"quantity\":1}],\"version\":%d}".formatted(po.get("lines").get(0).get("id").asLong(),
                        po.get("version").asLong()))
                .andExpect(status().isConflict());

        JsonNode sent = read(send(manager, post("/api/v1/admin/purchase-orders/" + id + "/send"),
                "{\"version\":" + po.get("version").asLong() + "}").andExpect(status().isOk()));
        assertThat(sent.get("status").asString()).isEqualTo("SENT");
        assertThat(sent.has("sentAt")).isTrue();
        long line9 = 0;
        long line10 = 0;
        for (JsonNode line : sent.get("lines")) {
            if (line.get("variantId").asLong() == size9) {
                line9 = line.get("id").asLong();
            } else {
                line10 = line.get("id").asLong();
            }
        }

        JsonNode partly = read(send(manager, post("/api/v1/admin/purchase-orders/" + id + "/receive"),
                "{\"lines\":[{\"lineId\":%d,\"quantity\":4},{\"lineId\":%d,\"quantity\":0}],\"version\":%d}"
                        .formatted(line9, line10, sent.get("version").asLong())).andExpect(status().isOk()));
        assertThat(partly.get("status").asString()).isEqualTo("PARTLY_RECEIVED");
        assertThat(level(size9, store)[0]).isEqualTo(4);
        assertThat(movements(size9, "RECEIVED")).isEqualTo(1);

        // More than still due is refused.
        send(manager, post("/api/v1/admin/purchase-orders/" + id + "/receive"),
                "{\"lines\":[{\"lineId\":%d,\"quantity\":3}],\"version\":%d}".formatted(line9, partly.get("version").asLong()))
                .andExpect(status().isBadRequest());

        JsonNode done = read(send(manager, post("/api/v1/admin/purchase-orders/" + id + "/receive"),
                "{\"lines\":[{\"lineId\":%d,\"quantity\":2},{\"lineId\":%d,\"quantity\":4}],\"version\":%d}"
                        .formatted(line9, line10, partly.get("version").asLong())).andExpect(status().isOk()));
        assertThat(done.get("status").asString()).isEqualTo("RECEIVED");
        assertThat(done.has("receivedAt")).isTrue();
        assertThat(level(size9, store)[0]).isEqualTo(6);
        assertThat(level(size10, store)[0]).isEqualTo(4);
        assertThat(jdbc.sql("SELECT count(*) FROM audit_log WHERE entity_type = 'purchase-order' AND entity_id = :e")
                .param("e", String.valueOf(id)).query(Long.class).single()).isEqualTo(4);

        // A supplier with orders is switched off, never deleted.
        send(manager, delete("/api/v1/admin/suppliers/" + supplierId), "{\"version\":" + supplier.get("version").asLong() + "}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("IN_USE"));
    }

    // --- locations ------------------------------------------------------------------------------

    @Test
    void aLocationWithStockCannotBeSwitchedOffAndItsCodeNeverChanges() throws Exception {
        JsonNode created = read(send(admin, post("/api/v1/admin/inventory/locations"), """
                {"code":"%s","name":"Montreal store","type":"STORE","shipsOnline":false,"city":"Montréal","province":"QC","active":true}"""
                .formatted(unique("ST-MTL").toUpperCase().replace("_", "-"))).andExpect(status().isCreated()));
        assertThat(created.get("province").asString()).isEqualTo("QC");
        String warehouseJson = jdbc.sql("SELECT code FROM location WHERE id = :id").param("id", warehouse).query(String.class).single();
        send(admin, put("/api/v1/admin/inventory/locations/" + warehouse), """
                {"code":"%s","name":"Closed","type":"WAREHOUSE","shipsOnline":false,"active":false,"version":0}"""
                .formatted(warehouseJson))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("IN_USE"));
        send(admin, put("/api/v1/admin/inventory/locations/" + warehouse), """
                {"code":"WH-NEW-99","name":"Renamed","type":"WAREHOUSE","shipsOnline":false,"active":true,"version":0}""")
                .andExpect(status().isBadRequest());
    }

    // --- permissions ----------------------------------------------------------------------------

    @Test
    void storeStaffCanLookUpStockButChangeNothing() throws Exception {
        Browser clerk = staff("STAFF");
        clerk.perform(get("/api/v1/admin/inventory").param("q", productName)).andExpect(status().isOk());
        clerk.perform(get("/api/v1/admin/inventory/locations")).andExpect(status().isOk());
        send(clerk, post("/api/v1/admin/inventory/adjustments"), adjust(size9, warehouse, "ADD", 1))
                .andExpect(status().isForbidden());
        clerk.perform(get("/api/v1/admin/transfers")).andExpect(status().isForbidden());
        clerk.perform(get("/api/v1/admin/suppliers")).andExpect(status().isForbidden());
        clerk.perform(get("/api/v1/admin/purchase-orders")).andExpect(status().isForbidden());

        Browser support = staff("ORDER_MANAGER");
        support.perform(get("/api/v1/admin/inventory")).andExpect(status().isForbidden());
        new Browser(mvc).perform(get("/api/v1/admin/inventory")).andExpect(status().isUnauthorized());
    }

    @Test
    void theStockCsvStartsWithAByteOrderMarkAndGuardsFormulas() throws Exception {
        jdbc.sql("UPDATE product SET name = :n WHERE id = :id").param("n", "=HYPERLINK(\"x\") " + productName)
                .param("id", productId).update();
        String csv = admin.perform(get("/api/v1/admin/inventory/export.csv")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(csv).startsWith("﻿sku,product,colour,size,product_status");
        assertThat(csv).contains("'=HYPERLINK").doesNotContain(",=HYPERLINK");
    }
}
