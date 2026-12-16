package com.blockandsole.shipping;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Shipments of an order, each with its own tracking (split shipments). Staff record them from the order
 * screen (Phase 9) through {@link #record}; dev seed data uses it too.
 */
@Service
public class ShipmentService {

    private final JdbcClient jdbc;
    private final CarrierProvider carriers;

    ShipmentService(JdbcClient jdbc, CarrierProvider carriers) {
        this.jdbc = jdbc;
        this.carriers = carriers;
    }

    public record ShipmentLine(String sku, String name, String size, int quantity) {
    }

    public record ShipmentView(long id, String carrier, String carrierName, String trackingNumber, String trackingUrl,
                               String status, Instant shippedAt, Instant deliveredAt, List<ShipmentLine> items) {
    }

    @Transactional(readOnly = true)
    public List<ShipmentView> forOrder(long orderId) {
        return jdbc.sql("""
                        SELECT id, carrier, tracking_number, tracking_url, status, shipped_at, delivered_at
                        FROM shipment WHERE order_id = :o ORDER BY shipped_at, id
                        """)
                .param("o", orderId)
                .query((rs, n) -> {
                    String carrier = rs.getString("carrier");
                    String number = rs.getString("tracking_number");
                    String url = "OTHER".equals(carrier) ? rs.getString("tracking_url") : carriers.trackingUrl(carrier, number);
                    Timestamp delivered = rs.getTimestamp("delivered_at");
                    return new ShipmentView(rs.getLong("id"), carrier, carriers.displayName(carrier), number, url,
                            rs.getString("status"), rs.getTimestamp("shipped_at").toInstant(),
                            delivered == null ? null : delivered.toInstant(), lines(rs.getLong("id")));
                })
                .list();
    }

    private List<ShipmentLine> lines(long shipmentId) {
        return jdbc.sql("""
                        SELECT oi.sku, oi.product_name, oi.size_label, si.quantity FROM shipment_item si
                        JOIN order_item oi ON oi.id = si.order_item_id WHERE si.shipment_id = :s ORDER BY oi.id
                        """)
                .param("s", shipmentId)
                .query((rs, n) -> new ShipmentLine(rs.getString("sku"), rs.getString("product_name"),
                        rs.getString("size_label"), rs.getInt("quantity")))
                .list();
    }

    /** Records a box sent with tracking. {@code items} maps order item id to quantity. Joins the caller's transaction. */
    @Transactional(propagation = Propagation.MANDATORY)
    public long record(long orderId, String carrier, String trackingNumber, String trackingUrl, Map<Long, Integer> items,
                       Instant shippedAt) {
        long id = jdbc.sql("""
                        INSERT INTO shipment (order_id, carrier, tracking_number, tracking_url, shipped_at)
                        VALUES (:o, :c, :n, :u, :at) RETURNING id
                        """)
                .param("o", orderId).param("c", carrier).param("n", trackingNumber).param("u", trackingUrl)
                .param("at", Timestamp.from(shippedAt)).query(Long.class).single();
        items.forEach((itemId, qty) -> jdbc.sql("""
                        INSERT INTO shipment_item (shipment_id, order_item_id, quantity)
                        SELECT :s, id, :q FROM order_item WHERE id = :i AND order_id = :o
                        """)
                .param("s", id).param("i", itemId).param("q", qty).param("o", orderId).update());
        return id;
    }

    /** The carrier has the box out for delivery. Joins the caller's transaction. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void outForDelivery(long shipmentId) {
        jdbc.sql("UPDATE shipment SET status = 'OUT_FOR_DELIVERY' WHERE id = :id AND status = 'SHIPPED'")
                .param("id", shipmentId).update();
    }

    /** Marks a shipment delivered. Joins the caller's transaction. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void delivered(long shipmentId, Instant at) {
        jdbc.sql("UPDATE shipment SET status = 'DELIVERED', delivered_at = :at WHERE id = :id")
                .param("id", shipmentId).param("at", Timestamp.from(at)).update();
    }
}
