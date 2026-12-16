-- Phase 8: inventory admin. Adjustment reasons, transfers between locations, suppliers and purchase orders.

-- Why staff changed stock by hand, and a short note. Older rows have neither.
ALTER TABLE stock_movement
    ADD COLUMN adjustment_reason VARCHAR(20),
    ADD COLUMN note VARCHAR(300);
ALTER TABLE stock_movement ADD CONSTRAINT stock_movement_adjustment_reason CHECK (
    adjustment_reason IS NULL
    OR (reason = 'ADJUSTMENT' AND adjustment_reason IN ('COUNT', 'DAMAGED', 'LOST', 'FOUND', 'OTHER')));
CREATE INDEX stock_movement_reason_idx ON stock_movement (reason, created_at DESC);

-- Low stock: a size whose units available across all active locations are at or below this number.
INSERT INTO setting (setting_key, value, description, is_public) VALUES
    ('inventory.low-stock-threshold', '5', 'A size is low on stock at or below this many units available (all locations)', FALSE)
ON CONFLICT (setting_key) DO NOTHING;

-- Transfers: stock leaves the source when sent (in transit) and arrives when received.
CREATE SEQUENCE stock_transfer_number_seq START 1001;

CREATE TABLE stock_transfer (
    id               BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    transfer_number  VARCHAR(20)  NOT NULL UNIQUE,
    from_location_id BIGINT       NOT NULL REFERENCES location (id) ON DELETE RESTRICT,
    to_location_id   BIGINT       NOT NULL REFERENCES location (id) ON DELETE RESTRICT,
    status           VARCHAR(20)  NOT NULL DEFAULT 'DRAFT'
        CHECK (status IN ('DRAFT', 'IN_TRANSIT', 'RECEIVED', 'CANCELLED')),
    note             VARCHAR(500),
    created_by       BIGINT       REFERENCES app_user (id) ON DELETE SET NULL,
    sent_at          TIMESTAMPTZ,
    sent_by          BIGINT       REFERENCES app_user (id) ON DELETE SET NULL,
    received_at      TIMESTAMPTZ,
    received_by      BIGINT       REFERENCES app_user (id) ON DELETE SET NULL,
    version          BIGINT       NOT NULL DEFAULT 0,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT stock_transfer_two_places CHECK (from_location_id <> to_location_id),
    CONSTRAINT stock_transfer_sent CHECK (status IN ('DRAFT', 'CANCELLED') OR sent_at IS NOT NULL),
    CONSTRAINT stock_transfer_received CHECK (status <> 'RECEIVED' OR received_at IS NOT NULL)
);
CREATE INDEX stock_transfer_status_idx ON stock_transfer (status, created_at DESC);
CREATE INDEX stock_transfer_from_idx ON stock_transfer (from_location_id);
CREATE INDEX stock_transfer_to_idx ON stock_transfer (to_location_id);

CREATE TABLE stock_transfer_line (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    transfer_id       BIGINT NOT NULL REFERENCES stock_transfer (id) ON DELETE CASCADE,
    variant_id        BIGINT NOT NULL REFERENCES product_variant (id) ON DELETE RESTRICT,
    quantity          INT    NOT NULL CHECK (quantity > 0 AND quantity <= 99999),
    -- Set when received; fewer than sent means units went missing on the way.
    received_quantity INT    CHECK (received_quantity >= 0),
    CONSTRAINT stock_transfer_line_unique UNIQUE (transfer_id, variant_id),
    CONSTRAINT stock_transfer_line_received CHECK (received_quantity IS NULL OR received_quantity <= quantity)
);
CREATE INDEX stock_transfer_line_variant_idx ON stock_transfer_line (variant_id);

CREATE TABLE supplier (
    id             BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    name           VARCHAR(120) NOT NULL,
    contact_name   VARCHAR(120),
    email          VARCHAR(254),
    phone          VARCHAR(40),
    address        VARCHAR(300),
    lead_time_days INT          CHECK (lead_time_days BETWEEN 0 AND 365),
    notes          VARCHAR(1000),
    active         BOOLEAN      NOT NULL DEFAULT TRUE,
    version        BIGINT       NOT NULL DEFAULT 0,
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at     TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX supplier_name_unique ON supplier (lower(name));

CREATE SEQUENCE purchase_order_number_seq START 1001;

CREATE TABLE purchase_order (
    id            BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    po_number     VARCHAR(20)  NOT NULL UNIQUE,
    supplier_id   BIGINT       NOT NULL REFERENCES supplier (id) ON DELETE RESTRICT,
    -- Where the goods are delivered and counted in.
    location_id   BIGINT       NOT NULL REFERENCES location (id) ON DELETE RESTRICT,
    status        VARCHAR(20)  NOT NULL DEFAULT 'DRAFT'
        CHECK (status IN ('DRAFT', 'SENT', 'PARTLY_RECEIVED', 'RECEIVED', 'CANCELLED')),
    expected_on   DATE,
    note          VARCHAR(500),
    created_by    BIGINT       REFERENCES app_user (id) ON DELETE SET NULL,
    sent_at       TIMESTAMPTZ,
    received_at   TIMESTAMPTZ,
    cancelled_at  TIMESTAMPTZ,
    version       BIGINT       NOT NULL DEFAULT 0,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT purchase_order_sent CHECK (status IN ('DRAFT', 'CANCELLED') OR sent_at IS NOT NULL),
    CONSTRAINT purchase_order_received CHECK (status <> 'RECEIVED' OR received_at IS NOT NULL),
    CONSTRAINT purchase_order_cancelled CHECK (status <> 'CANCELLED' OR cancelled_at IS NOT NULL)
);
CREATE INDEX purchase_order_status_idx ON purchase_order (status, created_at DESC);
CREATE INDEX purchase_order_supplier_idx ON purchase_order (supplier_id);
CREATE INDEX purchase_order_location_idx ON purchase_order (location_id);

CREATE TABLE purchase_order_line (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    purchase_order_id BIGINT        NOT NULL REFERENCES purchase_order (id) ON DELETE CASCADE,
    variant_id        BIGINT        NOT NULL REFERENCES product_variant (id) ON DELETE RESTRICT,
    quantity_ordered  INT           NOT NULL CHECK (quantity_ordered > 0 AND quantity_ordered <= 99999),
    quantity_received INT           NOT NULL DEFAULT 0 CHECK (quantity_received >= 0),
    -- Seen and set only by staff with cost.view.
    unit_cost         NUMERIC(10, 2) CHECK (unit_cost >= 0),
    CONSTRAINT purchase_order_line_unique UNIQUE (purchase_order_id, variant_id),
    CONSTRAINT purchase_order_line_received CHECK (quantity_received <= quantity_ordered)
);
CREATE INDEX purchase_order_line_variant_idx ON purchase_order_line (variant_id);
