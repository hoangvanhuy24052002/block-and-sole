-- Phase 6: shipments and tracking, customer cancellation, reviews and ratings (spec sections 11 and 13).

-- Shipments: one order can ship in several boxes (split shipments). Tracking is entered by hand for now
-- (Phase 9 admin screens); CarrierProvider builds the tracking link from the carrier and number.
CREATE TABLE shipment (
    id               BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    order_id         BIGINT       NOT NULL REFERENCES customer_order (id) ON DELETE CASCADE,
    carrier          VARCHAR(20)  NOT NULL CHECK (carrier IN ('CANADA_POST', 'PUROLATOR', 'UPS', 'FEDEX', 'DHL', 'OTHER')),
    tracking_number  VARCHAR(60)  NOT NULL CHECK (tracking_number ~ '^[A-Za-z0-9-]{4,60}$'),
    -- Only for carrier OTHER; known carriers get their link from CarrierProvider.
    tracking_url     VARCHAR(500) CHECK (tracking_url IS NULL OR tracking_url ~ '^https://'),
    status           VARCHAR(20)  NOT NULL DEFAULT 'SHIPPED' CHECK (status IN ('SHIPPED', 'OUT_FOR_DELIVERY', 'DELIVERED')),
    shipped_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    delivered_at     TIMESTAMPTZ,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT shipment_delivered CHECK ((status = 'DELIVERED') = (delivered_at IS NOT NULL))
);
CREATE INDEX shipment_order_idx ON shipment (order_id);

CREATE TABLE shipment_item (
    shipment_id    BIGINT NOT NULL REFERENCES shipment (id) ON DELETE CASCADE,
    order_item_id  BIGINT NOT NULL REFERENCES order_item (id) ON DELETE CASCADE,
    quantity       INT    NOT NULL CHECK (quantity BETWEEN 1 AND 10),
    PRIMARY KEY (shipment_id, order_item_id)
);
CREATE INDEX shipment_item_item_idx ON shipment_item (order_item_id);

-- A paid order cancelled by the customer puts its stock back.
ALTER TABLE stock_movement DROP CONSTRAINT stock_movement_reason;
ALTER TABLE stock_movement ADD CONSTRAINT stock_movement_reason CHECK (reason IN
    ('OPENING_BALANCE', 'ADJUSTMENT', 'RECEIVED', 'RESERVED', 'RELEASED', 'EXPIRED', 'SOLD',
     'TRANSFER_OUT', 'TRANSFER_IN', 'RETURNED', 'CANCELLED'));

-- Who cancelled, for the order timeline (the customer, staff, or the system).
ALTER TABLE customer_order ADD COLUMN cancelled_at TIMESTAMPTZ;
CREATE INDEX customer_order_email_idx ON customer_order (lower(email));

-- Reviews: one per customer per product. Never hidden for being negative; only moderation hides one.
-- "Verified purchase" is not stored: it is worked out when reading, from a delivered or collected order.
CREATE TABLE product_review (
    id                 BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    product_id         BIGINT        NOT NULL REFERENCES product (id) ON DELETE CASCADE,
    user_id            BIGINT        REFERENCES app_user (id) ON DELETE SET NULL,
    -- Shown as "First L."; copied so a renamed or deleted account keeps the review readable.
    author_name        VARCHAR(70)   NOT NULL,
    rating             SMALLINT      NOT NULL CHECK (rating BETWEEN 1 AND 5),
    title              VARCHAR(100)  NOT NULL,
    body               VARCHAR(5000) NOT NULL,
    fit                VARCHAR(10)   CHECK (fit IN ('SMALL', 'TRUE', 'LARGE')),
    size_label         VARCHAR(20),
    status             VARCHAR(10)   NOT NULL DEFAULT 'PUBLISHED' CHECK (status IN ('PUBLISHED', 'HIDDEN')),
    hidden_reason      VARCHAR(300),
    moderated_by       BIGINT        REFERENCES app_user (id) ON DELETE SET NULL,
    moderated_at       TIMESTAMPTZ,
    helpful_count      INT           NOT NULL DEFAULT 0 CHECK (helpful_count >= 0),
    open_reports       INT           NOT NULL DEFAULT 0 CHECK (open_reports >= 0),
    -- Sample reviews in dev data (spec section 6): labelled "Demo review" on the page.
    demo               BOOLEAN       NOT NULL DEFAULT FALSE,
    created_at         TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at         TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT product_review_hidden CHECK ((status = 'HIDDEN') = (hidden_reason IS NOT NULL))
);
CREATE UNIQUE INDEX product_review_one_per_customer ON product_review (product_id, user_id) WHERE user_id IS NOT NULL;
CREATE INDEX product_review_product_idx ON product_review (product_id, created_at DESC) WHERE status = 'PUBLISHED';
CREATE INDEX product_review_user_idx ON product_review (user_id) WHERE user_id IS NOT NULL;
CREATE INDEX product_review_reported_idx ON product_review (open_reports DESC, created_at) WHERE open_reports > 0;

CREATE TABLE review_image (
    id           BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    review_id    BIGINT       NOT NULL REFERENCES product_review (id) ON DELETE CASCADE,
    provider     VARCHAR(20)  NOT NULL,
    storage_key  VARCHAR(300) NOT NULL,
    url          VARCHAR(500) NOT NULL,
    format       VARCHAR(10)  NOT NULL,
    width        INT          NOT NULL CHECK (width > 0),
    height       INT          NOT NULL CHECK (height > 0),
    file_size    INT          NOT NULL CHECK (file_size > 0),
    position     SMALLINT     NOT NULL DEFAULT 0,
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX review_image_review_idx ON review_image (review_id, position);

CREATE TABLE review_vote (
    review_id   BIGINT      NOT NULL REFERENCES product_review (id) ON DELETE CASCADE,
    user_id     BIGINT      NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (review_id, user_id)
);
CREATE INDEX review_vote_user_idx ON review_vote (user_id);

CREATE TABLE review_report (
    id           BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    review_id    BIGINT       NOT NULL REFERENCES product_review (id) ON DELETE CASCADE,
    user_id      BIGINT       REFERENCES app_user (id) ON DELETE SET NULL,
    reason       VARCHAR(20)  NOT NULL CHECK (reason IN ('SPAM', 'OFFENSIVE', 'OFF_TOPIC', 'PERSONAL_INFO', 'OTHER')),
    note         VARCHAR(500),
    resolved_at  TIMESTAMPTZ,
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX review_report_once ON review_report (review_id, user_id) WHERE user_id IS NOT NULL;
CREATE INDEX review_report_open_idx ON review_report (review_id) WHERE resolved_at IS NULL;

INSERT INTO permission (code, description) VALUES ('review.moderate', 'Hide and restore reported reviews');
INSERT INTO role_permission (role_code, permission_code) VALUES ('ADMIN', 'review.moderate');
