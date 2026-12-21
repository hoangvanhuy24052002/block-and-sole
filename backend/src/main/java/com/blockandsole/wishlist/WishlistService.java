package com.blockandsole.wishlist;

import com.blockandsole.cart.CartApi;
import com.blockandsole.cart.CartService;
import com.blockandsole.cart.CartService.CartOwner;
import com.blockandsole.catalog.ImageUrls;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import com.blockandsole.wishlist.WishlistApi.AddItemRequest;
import com.blockandsole.wishlist.WishlistApi.WishlistItem;
import com.blockandsole.wishlist.WishlistApi.WishlistView;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The signed-in customer's saved items (spec section 8). One list per customer, created on the first
 * save. Items are a colour, or a colour in one size; saving the same thing twice keeps one row.
 */
@Service
public class WishlistService {

    static final int MAX_ITEMS = 100;
    private static final Logger log = LoggerFactory.getLogger(WishlistService.class);

    private final JdbcClient jdbc;
    private final ImageUrls images;
    private final Clock clock;
    private final CartService carts;

    WishlistService(JdbcClient jdbc, ImageUrls images, Clock clock, CartService carts) {
        this.jdbc = jdbc;
        this.images = images;
        this.clock = clock;
        this.carts = carts;
    }

    @Transactional(readOnly = true)
    public WishlistView get(long userId) {
        List<WishlistItem> items = jdbc.sql("""
                        SELECT wi.id, wi.created_at, p.slug, p.name, p.status, b.name AS brand_name,
                               c.name AS colourway_name, c.style_code, v.sku, v.size_label, v.active AS variant_active,
                               cl.id AS listed_id, cl.price, cl.regular_price, cl.discount_percent, cl.currency,
                               cl.available, COALESCE(va.available, 0) AS variant_available, %s
                        FROM wishlist w
                        JOIN wishlist_item wi ON wi.wishlist_id = w.id
                        JOIN colourway c ON c.id = wi.colourway_id
                        JOIN product p ON p.id = c.product_id
                        JOIN brand b ON b.id = p.brand_id
                        LEFT JOIN colourway_listing cl ON cl.id = c.id
                        LEFT JOIN product_image i ON i.id = cl.primary_image_id
                        LEFT JOIN product_variant v ON v.id = wi.variant_id
                        LEFT JOIN variant_online_availability va ON va.variant_id = v.id
                        WHERE w.user_id = :userId
                        ORDER BY wi.created_at DESC, wi.id DESC
                        """.formatted(ImageUrls.columns("i", "img")))
                .param("userId", userId)
                .query((rs, n) -> item(rs))
                .list();
        return new WishlistView(items, MAX_ITEMS);
    }

    /** Saves a visible colour (and size). Returns the list; saving something already saved changes nothing. */
    @Transactional
    public WishlistView add(long userId, AddItemRequest request) {
        Long colourwayId = jdbc.sql("""
                        SELECT cl.id FROM colourway_listing cl JOIN product p ON p.id = cl.product_id
                        WHERE cl.style_code = :style AND p.status IN ('ACTIVE', 'COMING_SOON')
                        """)
                .param("style", request.styleCode())
                .query(Long.class)
                .optional()
                .orElseThrow(() -> ApiException.notFound("Product"));
        Long variantId = null;
        if (request.sku() != null && !request.sku().isBlank()) {
            variantId = jdbc.sql("SELECT id FROM product_variant WHERE sku = :sku AND colourway_id = :cw AND active")
                    .param("sku", request.sku())
                    .param("cw", colourwayId)
                    .query(Long.class)
                    .optional()
                    .orElseThrow(() -> ApiException.notFound("Size"));
        }
        Timestamp now = Timestamp.from(clock.instant());
        long wishlistId = jdbc.sql("""
                        INSERT INTO wishlist (user_id, created_at) VALUES (:userId, :now)
                        ON CONFLICT (user_id) DO UPDATE SET user_id = EXCLUDED.user_id
                        RETURNING id
                        """)
                .param("userId", userId)
                .param("now", now)
                .query(Long.class)
                .single();
        // Serialises saves of one customer, so the limit cannot be passed by saving in parallel.
        jdbc.sql("SELECT id FROM wishlist WHERE id = :id FOR UPDATE").param("id", wishlistId).query(Long.class).single();
        boolean exists = jdbc.sql("""
                        SELECT EXISTS (SELECT 1 FROM wishlist_item WHERE wishlist_id = :w AND colourway_id = :cw
                                       AND variant_id IS NOT DISTINCT FROM :v)
                        """)
                .param("w", wishlistId)
                .param("cw", colourwayId)
                .param("v", variantId, java.sql.Types.BIGINT)
                .query(Boolean.class)
                .single();
        if (!exists) {
            long count = jdbc.sql("SELECT count(*) FROM wishlist_item WHERE wishlist_id = :w")
                    .param("w", wishlistId)
                    .query(Long.class)
                    .single();
            if (count >= MAX_ITEMS) {
                throw new ApiException(ErrorCode.LIMIT_REACHED,
                        "Your wishlist is full (" + MAX_ITEMS + " items). Remove something to save this.");
            }
            jdbc.sql("""
                            INSERT INTO wishlist_item (wishlist_id, colourway_id, variant_id, created_at, seen_price)
                            VALUES (:w, :cw, :v, :now, colourway_price_now(:cw))
                            """)
                    .param("w", wishlistId)
                    .param("cw", colourwayId)
                    .param("v", variantId, java.sql.Types.BIGINT)
                    .param("now", now)
                    .update();
            log.info("Account {} saved an item to its wishlist", userId);
        }
        return get(userId);
    }

    /** Removes one of the customer's items. Another customer's item id answers 404, like a missing one. */
    @Transactional
    public void remove(long userId, long itemId) {
        int removed = jdbc.sql("""
                        DELETE FROM wishlist_item wi USING wishlist w
                        WHERE wi.id = :id AND wi.wishlist_id = w.id AND w.user_id = :userId
                        """)
                .param("id", itemId)
                .param("userId", userId)
                .update();
        if (removed == 0) {
            throw ApiException.notFound("Wishlist item");
        }
    }

    /**
     * Puts a saved size in the bag (one pair) and takes it off the wishlist, in one transaction: if the
     * bag refuses (sold out, limit), the item stays saved. An item without a size answers CONFLICT.
     */
    @Transactional
    public WishlistView moveToBag(long userId, long itemId) {
        String sku = jdbc.sql("""
                        SELECT v.sku FROM wishlist_item wi JOIN wishlist w ON w.id = wi.wishlist_id
                        LEFT JOIN product_variant v ON v.id = wi.variant_id
                        WHERE wi.id = :id AND w.user_id = :userId
                        """)
                .param("id", itemId).param("userId", userId)
                .query((rs, n) -> java.util.Optional.ofNullable(rs.getString("sku")))
                .optional()
                .orElseThrow(() -> ApiException.notFound("Wishlist item"))
                .orElseThrow(() -> new ApiException(ErrorCode.CONFLICT, "Choose a size on the product page first."));
        carts.add(CartOwner.user(userId), new CartApi.AddItemRequest(sku, 1));
        remove(userId, itemId);
        log.info("Account {} moved a wishlist item to its bag", userId);
        return get(userId);
    }

    private WishlistItem item(ResultSet rs) throws SQLException {
        String status = rs.getString("status");
        boolean listed = rs.getObject("listed_id") != null
                && ("ACTIVE".equals(status) || "COMING_SOON".equals(status));
        String sku = rs.getString("sku");
        String state;
        if (!listed || (sku != null && !rs.getBoolean("variant_active"))) {
            state = "UNAVAILABLE";
        } else if ("COMING_SOON".equals(status)) {
            state = "COMING_SOON";
        } else if (rs.getInt("available") <= 0) {
            state = "SOLD_OUT";
        } else if (sku != null && rs.getInt("variant_available") <= 0) {
            state = "SIZE_SOLD_OUT";
        } else {
            state = "AVAILABLE";
        }
        return new WishlistItem(rs.getLong("id"), listed ? rs.getString("slug") : null, rs.getString("name"),
                rs.getString("brand_name"), rs.getString("colourway_name"), rs.getString("style_code"), sku,
                rs.getString("size_label"), listed ? rs.getBigDecimal("price") : null,
                listed ? rs.getBigDecimal("regular_price") : null, listed ? rs.getInt("discount_percent") : 0,
                listed ? rs.getString("currency") : null, state, listed ? images.read(rs, "img") : null,
                rs.getTimestamp("created_at").toInstant());
    }
}
