-- Phase 4: stock movements, reservations, carts.

-- Append-only record of every change to inventory (spec section 10). on_hand_change and
-- reserved_change are the differences applied to the inventory row in the same transaction.
CREATE TABLE stock_movement (
    id               BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    variant_id       BIGINT       NOT NULL REFERENCES product_variant (id) ON DELETE RESTRICT,
    location_id      BIGINT       NOT NULL REFERENCES location (id) ON DELETE RESTRICT,
    on_hand_change   INT          NOT NULL DEFAULT 0,
    reserved_change  INT          NOT NULL DEFAULT 0,
    reason           VARCHAR(30)  NOT NULL,
    -- What caused it, e.g. a reservation id or a checkout reference. Never personal data.
    reference        VARCHAR(100),
    -- Who caused it; NULL for the system (customers' checkouts, scheduled jobs).
    user_id          BIGINT       REFERENCES app_user (id) ON DELETE SET NULL,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT stock_movement_changes CHECK (on_hand_change <> 0 OR reserved_change <> 0),
    CONSTRAINT stock_movement_reason CHECK (reason IN
        ('OPENING_BALANCE', 'ADJUSTMENT', 'RECEIVED', 'RESERVED', 'RELEASED', 'EXPIRED', 'SOLD',
         'TRANSFER_OUT', 'TRANSFER_IN', 'RETURNED'))
);
CREATE INDEX stock_movement_variant_idx ON stock_movement (variant_id, created_at DESC);
CREATE INDEX stock_movement_location_idx ON stock_movement (location_id, created_at DESC);
CREATE INDEX stock_movement_user_idx ON stock_movement (user_id) WHERE user_id IS NOT NULL;

-- Stock that existed before movements were recorded (dev seed data) gets its opening entry.
INSERT INTO stock_movement (variant_id, location_id, on_hand_change, reason, reference)
SELECT variant_id, location_id, on_hand, 'OPENING_BALANCE', 'V6' FROM inventory WHERE on_hand > 0;

-- Append-only: history cannot be edited or removed, even by mistake.
CREATE FUNCTION stock_movement_append_only() RETURNS trigger AS $$
BEGIN
    RAISE EXCEPTION 'stock_movement is append-only';
END;
$$ LANGUAGE plpgsql;
CREATE TRIGGER stock_movement_no_update BEFORE UPDATE OR DELETE ON stock_movement
    FOR EACH ROW EXECUTE FUNCTION stock_movement_append_only();

-- Units held for a checkout. Adding to the bag never reserves; starting payment does, for 15 minutes.
CREATE TABLE stock_reservation (
    id           BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    variant_id   BIGINT       NOT NULL REFERENCES product_variant (id) ON DELETE RESTRICT,
    location_id  BIGINT       NOT NULL REFERENCES location (id) ON DELETE RESTRICT,
    quantity     INT          NOT NULL CHECK (quantity > 0),
    -- The checkout that holds it (an order number from Phase 5).
    reference    VARCHAR(100) NOT NULL,
    status       VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE',
    expires_at   TIMESTAMPTZ  NOT NULL,
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT stock_reservation_status CHECK (status IN ('ACTIVE', 'RELEASED', 'EXPIRED', 'CONSUMED')),
    FOREIGN KEY (variant_id, location_id) REFERENCES inventory (variant_id, location_id) ON DELETE RESTRICT
);
CREATE INDEX stock_reservation_reference_idx ON stock_reservation (reference);
CREATE INDEX stock_reservation_expiry_idx ON stock_reservation (expires_at) WHERE status = 'ACTIVE';
CREATE INDEX stock_reservation_inventory_idx ON stock_reservation (variant_id, location_id);

-- A bag: either a signed-in customer's (one per account) or a guest's, found by the SHA-256 of the
-- random ID in the guest's HttpOnly cookie. Guest bags untouched for 30 days are deleted.
CREATE TABLE cart (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id           BIGINT       UNIQUE REFERENCES app_user (id) ON DELETE CASCADE,
    guest_token_hash  CHAR(64)     UNIQUE,
    currency          CHAR(3)      NOT NULL DEFAULT 'CAD',
    -- A one-off explanation for the customer, e.g. MERGE_CAPPED after bags were combined at sign-in.
    notice            VARCHAR(30),
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT cart_owner CHECK ((user_id IS NULL) <> (guest_token_hash IS NULL)),
    CONSTRAINT cart_guest_hash_hex CHECK (guest_token_hash IS NULL OR guest_token_hash ~ '^[0-9a-f]{64}$'),
    CONSTRAINT cart_notice CHECK (notice IS NULL OR notice IN ('MERGE_CAPPED'))
);
CREATE INDEX cart_guest_updated_idx ON cart (updated_at) WHERE user_id IS NULL;

-- One line per size. price_seen is the unit price the customer last saw, so a later change
-- can be explained ("Price dropped from $120.00 to $99.99").
CREATE TABLE cart_item (
    id               BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    cart_id          BIGINT        NOT NULL REFERENCES cart (id) ON DELETE CASCADE,
    variant_id       BIGINT        NOT NULL REFERENCES product_variant (id) ON DELETE CASCADE,
    quantity         INT           NOT NULL,
    saved_for_later  BOOLEAN       NOT NULL DEFAULT FALSE,
    price_seen       NUMERIC(12,2) NOT NULL CHECK (price_seen > 0),
    created_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT cart_item_quantity CHECK (quantity BETWEEN 1 AND 10),
    CONSTRAINT cart_item_unique UNIQUE (cart_id, variant_id)
);
CREATE INDEX cart_item_variant_idx ON cart_item (variant_id);
