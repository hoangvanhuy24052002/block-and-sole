-- Phase 5b: orders, payments, processed payment events, idempotent checkout (spec sections 9 and 11).

CREATE TABLE customer_order (
    id                  BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    order_number        VARCHAR(20)   NOT NULL UNIQUE CHECK (order_number ~ '^BS-[0-9A-Z]{8}$'),
    user_id             BIGINT        REFERENCES app_user (id) ON DELETE SET NULL,
    -- The bag the order came from, so a guest can see its own confirmation and the bag is emptied once paid.
    cart_id             BIGINT        REFERENCES cart (id) ON DELETE SET NULL,
    guest_token_hash    CHAR(64),
    email               VARCHAR(254)  NOT NULL,
    first_name          VARCHAR(60)   NOT NULL,
    last_name           VARCHAR(60)   NOT NULL,
    phone               VARCHAR(30),
    delivery_method     VARCHAR(10)   NOT NULL CHECK (delivery_method IN ('STANDARD', 'EXPRESS', 'PICKUP')),
    -- Copied at order time; later address-book edits never change an order. NULL for pickup.
    ship_line1          VARCHAR(120),
    ship_line2          VARCHAR(120),
    ship_city           VARCHAR(80),
    ship_province       CHAR(2),
    ship_postal_code    VARCHAR(7),
    country             CHAR(2)       NOT NULL DEFAULT 'CA',
    pickup_location_id  BIGINT        REFERENCES location (id) ON DELETE RESTRICT,
    -- Where tax was charged: the shipping province, or the store's for pickup.
    tax_province        CHAR(2)       NOT NULL,
    currency            CHAR(3)       NOT NULL DEFAULT 'CAD',
    subtotal            NUMERIC(12,2) NOT NULL CHECK (subtotal >= 0),
    discount            NUMERIC(12,2) NOT NULL DEFAULT 0 CHECK (discount >= 0),
    shipping            NUMERIC(12,2) NOT NULL DEFAULT 0 CHECK (shipping >= 0),
    tax                 NUMERIC(12,2) NOT NULL DEFAULT 0 CHECK (tax >= 0),
    total               NUMERIC(12,2) NOT NULL CHECK (total >= 0),
    coupon_id           BIGINT        REFERENCES coupon (id) ON DELETE SET NULL,
    coupon_code         VARCHAR(40),
    status              VARCHAR(20)   NOT NULL DEFAULT 'AWAITING_PAYMENT' CHECK (status IN
                            ('AWAITING_PAYMENT', 'CONFIRMED', 'PROCESSING', 'PACKED', 'SHIPPED', 'OUT_FOR_DELIVERY',
                             'DELIVERED', 'READY_FOR_PICKUP', 'COLLECTED', 'CANCELLED', 'EXPIRED')),
    payment_status      VARCHAR(20)   NOT NULL DEFAULT 'PENDING' CHECK (payment_status IN
                            ('PENDING', 'PAID', 'FAILED', 'PARTIALLY_REFUNDED', 'REFUNDED')),
    -- Payment must start before this; then the reservations and the coupon use are given back.
    expires_at          TIMESTAMPTZ   NOT NULL,
    paid_at             TIMESTAMPTZ,
    version             BIGINT        NOT NULL DEFAULT 0,
    created_at          TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT customer_order_total CHECK (total = subtotal - discount + shipping + tax),
    CONSTRAINT customer_order_address CHECK (delivery_method = 'PICKUP'
        OR (ship_line1 IS NOT NULL AND ship_city IS NOT NULL AND ship_province IS NOT NULL AND ship_postal_code IS NOT NULL)),
    CONSTRAINT customer_order_pickup CHECK ((delivery_method = 'PICKUP') = (pickup_location_id IS NOT NULL))
);
CREATE INDEX customer_order_user_idx ON customer_order (user_id, created_at DESC) WHERE user_id IS NOT NULL;
CREATE INDEX customer_order_cart_idx ON customer_order (cart_id) WHERE cart_id IS NOT NULL;
CREATE INDEX customer_order_expiry_idx ON customer_order (expires_at) WHERE status = 'AWAITING_PAYMENT';
CREATE INDEX customer_order_coupon_idx ON customer_order (coupon_id) WHERE coupon_id IS NOT NULL;
CREATE INDEX customer_order_pickup_idx ON customer_order (pickup_location_id) WHERE pickup_location_id IS NOT NULL;

-- Product details copied onto the order, so later catalogue edits never change it.
CREATE TABLE order_item (
    id             BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    order_id       BIGINT        NOT NULL REFERENCES customer_order (id) ON DELETE CASCADE,
    variant_id     BIGINT        REFERENCES product_variant (id) ON DELETE SET NULL,
    sku            VARCHAR(60)   NOT NULL,
    product_name   VARCHAR(160)  NOT NULL,
    brand_name     VARCHAR(120)  NOT NULL,
    colourway      VARCHAR(120)  NOT NULL,
    size_label     VARCHAR(20)   NOT NULL,
    tax_category   VARCHAR(30)   NOT NULL,
    unit_price     NUMERIC(12,2) NOT NULL CHECK (unit_price >= 0),
    quantity       INT           NOT NULL CHECK (quantity BETWEEN 1 AND 10),
    line_subtotal  NUMERIC(12,2) NOT NULL CHECK (line_subtotal >= 0),
    discount       NUMERIC(12,2) NOT NULL DEFAULT 0 CHECK (discount >= 0),
    line_total     NUMERIC(12,2) NOT NULL CHECK (line_total >= 0),
    CONSTRAINT order_item_total CHECK (line_total = line_subtotal - discount)
);
CREATE INDEX order_item_order_idx ON order_item (order_id);
CREATE INDEX order_item_variant_idx ON order_item (variant_id);

-- Tax charged per tax type, for the invoice (Phase 6).
CREATE TABLE order_tax (
    order_id  BIGINT        NOT NULL REFERENCES customer_order (id) ON DELETE CASCADE,
    tax_type  VARCHAR(5)    NOT NULL CHECK (tax_type IN ('GST', 'PST', 'HST', 'QST')),
    rate      NUMERIC(7,5)  NOT NULL,
    amount    NUMERIC(12,2) NOT NULL CHECK (amount >= 0),
    PRIMARY KEY (order_id, tax_type)
);

-- Every change to the order status or the payment status, with time and reason.
CREATE TABLE order_status_history (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    order_id    BIGINT       NOT NULL REFERENCES customer_order (id) ON DELETE CASCADE,
    field       VARCHAR(10)  NOT NULL CHECK (field IN ('ORDER', 'PAYMENT')),
    from_status VARCHAR(20),
    to_status   VARCHAR(20)  NOT NULL,
    note        VARCHAR(300),
    user_id     BIGINT       REFERENCES app_user (id) ON DELETE SET NULL,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX order_status_history_order_idx ON order_status_history (order_id, created_at);

-- One attempt to take money for an order with a provider (Stripe). Card data never reaches us.
CREATE TABLE payment (
    id            BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    order_id      BIGINT        NOT NULL REFERENCES customer_order (id) ON DELETE RESTRICT,
    provider      VARCHAR(20)   NOT NULL,
    provider_ref  VARCHAR(100)  NOT NULL UNIQUE,
    amount        NUMERIC(12,2) NOT NULL CHECK (amount >= 0),
    currency      CHAR(3)       NOT NULL,
    status        VARCHAR(20)   NOT NULL DEFAULT 'PENDING' CHECK (status IN
                      ('PENDING', 'SUCCEEDED', 'FAILED', 'CANCELLED', 'REFUND_PENDING', 'REFUNDED')),
    created_at    TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ   NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX payment_one_open_per_order ON payment (order_id) WHERE status IN ('PENDING', 'SUCCEEDED');

-- Provider events already handled: a duplicate or replayed webhook is ignored.
CREATE TABLE payment_event (
    id            BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    provider      VARCHAR(20)   NOT NULL,
    event_id      VARCHAR(100)  NOT NULL,
    type          VARCHAR(60)   NOT NULL,
    provider_ref  VARCHAR(100),
    created_at    TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT payment_event_unique UNIQUE (provider, event_id)
);

-- Idempotent checkout: the same key from the same bag always returns the same order.
CREATE TABLE checkout_request (
    owner_key        VARCHAR(80)   NOT NULL,
    idempotency_key  VARCHAR(100)  NOT NULL,
    order_id         BIGINT        NOT NULL REFERENCES customer_order (id) ON DELETE CASCADE,
    created_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    PRIMARY KEY (owner_key, idempotency_key)
);
CREATE INDEX checkout_request_order_idx ON checkout_request (order_id);

-- The outbox also carries payment work (cancel or refund at the provider) with retries.
ALTER TABLE outbox_message DROP CONSTRAINT outbox_message_kind;
ALTER TABLE outbox_message ADD CONSTRAINT outbox_message_kind CHECK (kind IN ('EMAIL', 'PAYMENT_CANCEL', 'PAYMENT_REFUND'));

-- Shoppers may read pickup stores (the store locator comes in Phase 14).
INSERT INTO setting (setting_key, value, description, is_public) VALUES
    ('store.tax-number', 'GST/HST 000000000 RT0001', 'Business tax number printed on invoices; replace before launch', FALSE)
ON CONFLICT (setting_key) DO NOTHING;
