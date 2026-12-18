-- Phase 13a: releases (spec section 17). A release belongs to one colourway: its time, state, purchase
-- limit, who may buy, and the Elite Collector early window. Customers' "Notify me" reminders for releases
-- and for sold-out sizes, and what each order bought of a release (for purchase limits).

-- The stored state is what staff decide. What customers see (Upcoming, Available, Sold out, Delayed,
-- Cancelled) is worked out from it, the release time on the server clock and stock (D81).
CREATE TABLE product_release (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    colourway_id    BIGINT       NOT NULL UNIQUE REFERENCES colourway (id) ON DELETE RESTRICT,
    release_at      TIMESTAMPTZ  NOT NULL,
    state           VARCHAR(10)  NOT NULL DEFAULT 'SCHEDULED' CHECK (state IN ('SCHEDULED', 'DELAYED', 'CANCELLED')),
    -- Pairs one customer may buy across all sizes of the colourway (D83).
    purchase_limit  SMALLINT     NOT NULL DEFAULT 1 CHECK (purchase_limit BETWEEN 1 AND 10),
    -- Only signed-in customers with a confirmed email may buy (D86).
    members_only    BOOLEAN      NOT NULL DEFAULT TRUE,
    -- Minutes before the release time that Elite Collectors may buy; NULL uses the setting, 0 means none (D84).
    early_minutes   SMALLINT     CHECK (early_minutes BETWEEN 0 AND 1440),
    -- Shown to customers when a release is delayed or cancelled.
    note            VARCHAR(300),
    version         INT          NOT NULL DEFAULT 0,
    created_by      BIGINT       REFERENCES app_user (id) ON DELETE SET NULL,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX product_release_time_idx ON product_release (release_at);

-- "Notify me" (D82): a release reminder for a colourway, or a restock alert for one size. Signed-in
-- customers only. One-shot: sent_at is set when the email is queued; setting it again starts a new one.
CREATE TABLE stock_alert (
    id            BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id       BIGINT       NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    kind          VARCHAR(8)   NOT NULL CHECK (kind IN ('RELEASE', 'RESTOCK')),
    colourway_id  BIGINT       NOT NULL REFERENCES colourway (id) ON DELETE CASCADE,
    variant_id    BIGINT       REFERENCES product_variant (id) ON DELETE CASCADE,
    sent_at       TIMESTAMPTZ,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT stock_alert_size CHECK ((kind = 'RESTOCK') = (variant_id IS NOT NULL))
);
CREATE UNIQUE INDEX stock_alert_release_once ON stock_alert (user_id, colourway_id) WHERE kind = 'RELEASE';
CREATE UNIQUE INDEX stock_alert_restock_once ON stock_alert (user_id, variant_id) WHERE kind = 'RESTOCK';
CREATE INDEX stock_alert_waiting_idx ON stock_alert (kind, colourway_id) WHERE sent_at IS NULL;
CREATE INDEX stock_alert_variant_idx ON stock_alert (variant_id) WHERE variant_id IS NOT NULL;

-- What an order took of a release, with who bought it, written with the order under a lock on the release
-- row. Purchase limits count these rows for orders that are not cancelled or expired (D83). The email and
-- the delivery address are kept only as SHA-256 hashes.
CREATE TABLE release_purchase (
    order_id      BIGINT      NOT NULL REFERENCES customer_order (id) ON DELETE CASCADE,
    release_id    BIGINT      NOT NULL REFERENCES product_release (id) ON DELETE RESTRICT,
    quantity      INT         NOT NULL CHECK (quantity > 0),
    user_id       BIGINT      REFERENCES app_user (id) ON DELETE SET NULL,
    email_hash    CHAR(64)    NOT NULL,
    address_hash  CHAR(64),
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (order_id, release_id)
);
CREATE INDEX release_purchase_release_idx ON release_purchase (release_id);
CREATE INDEX release_purchase_user_idx ON release_purchase (release_id, user_id) WHERE user_id IS NOT NULL;
CREATE INDEX release_purchase_email_idx ON release_purchase (release_id, email_hash);
CREATE INDEX release_purchase_address_idx ON release_purchase (release_id, address_hash) WHERE address_hash IS NOT NULL;

-- Elite Collector early release access (D84), edited with the other Rewards settings.
INSERT INTO setting (setting_key, value, description, is_public) VALUES
    ('rewards.elite-early-release-minutes', '30',
     'Minutes before a release opens that Elite Collectors can buy (each release can change it)', TRUE)
ON CONFLICT (setting_key) DO NOTHING;
