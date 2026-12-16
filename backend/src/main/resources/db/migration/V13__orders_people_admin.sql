-- Phase 9: order handling for staff (pick, pack, ship, pickup queue, refunds, notes), customers and staff
-- (spec sections 5, 11 and 14).

-- Staff invitations: an invited account has no usable password until the person opens the emailed link.
-- SUSPENDED (customers) and DISABLED (staff) keep the reason staff gave.
ALTER TABLE app_user DROP CONSTRAINT app_user_status;
ALTER TABLE app_user ADD CONSTRAINT app_user_status CHECK (status IN ('ACTIVE', 'INVITED', 'SUSPENDED', 'DISABLED'));
ALTER TABLE app_user ADD COLUMN status_reason VARCHAR(300);
ALTER TABLE app_user ADD COLUMN status_changed_at TIMESTAMPTZ;
ALTER TABLE app_user ADD CONSTRAINT app_user_suspended_reason CHECK (status <> 'SUSPENDED' OR status_reason IS NOT NULL);
-- The store a staff member works at: pickup orders and stock lookup for that store (role STAFF).
ALTER TABLE app_user ADD COLUMN assigned_location_id BIGINT REFERENCES location (id) ON DELETE RESTRICT;
CREATE INDEX app_user_location_idx ON app_user (assigned_location_id) WHERE assigned_location_id IS NOT NULL;
ALTER TABLE app_user ADD COLUMN invited_by BIGINT REFERENCES app_user (id) ON DELETE SET NULL;

ALTER TABLE user_token DROP CONSTRAINT user_token_purpose;
ALTER TABLE user_token ADD CONSTRAINT user_token_purpose
    CHECK (purpose IN ('VERIFY_EMAIL', 'RESET_PASSWORD', 'CHANGE_EMAIL', 'INVITE'));

-- Internal notes. Customers never see them.
CREATE TABLE order_note (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    order_id    BIGINT        NOT NULL REFERENCES customer_order (id) ON DELETE CASCADE,
    body        VARCHAR(1000) NOT NULL CHECK (length(btrim(body)) > 0),
    author_id   BIGINT        REFERENCES app_user (id) ON DELETE SET NULL,
    created_at  TIMESTAMPTZ   NOT NULL DEFAULT now()
);
CREATE INDEX order_note_order_idx ON order_note (order_id, created_at);

CREATE TABLE customer_note (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id     BIGINT        NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    body        VARCHAR(1000) NOT NULL CHECK (length(btrim(body)) > 0),
    author_id   BIGINT        REFERENCES app_user (id) ON DELETE SET NULL,
    created_at  TIMESTAMPTZ   NOT NULL DEFAULT now()
);
CREATE INDEX customer_note_user_idx ON customer_note (user_id, created_at);

-- Money given back so far, across every refund of the order (automatic full refunds included).
ALTER TABLE customer_order ADD COLUMN refunded_total NUMERIC(12,2) NOT NULL DEFAULT 0;
ALTER TABLE customer_order ADD CONSTRAINT customer_order_refunded
    CHECK (refunded_total >= 0 AND refunded_total <= total);
UPDATE customer_order SET refunded_total = total WHERE payment_status = 'REFUNDED';
CREATE INDEX customer_order_status_idx ON customer_order (status, created_at DESC);

-- A refund staff issue: part or all of what is left. Sent to the provider through the outbox.
-- Items sent back are Phase 11 (returns); a refund here never changes stock.
CREATE TABLE refund (
    id            BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    order_id      BIGINT        NOT NULL REFERENCES customer_order (id) ON DELETE RESTRICT,
    payment_ref   VARCHAR(100)  NOT NULL,
    amount        NUMERIC(12,2) NOT NULL CHECK (amount > 0),
    reason        VARCHAR(30)   NOT NULL CHECK (reason IN
                      ('PRICE_ADJUSTMENT', 'DAMAGED', 'LATE_DELIVERY', 'MISSING_ITEM', 'GOODWILL', 'OTHER')),
    note          VARCHAR(500),
    status        VARCHAR(20)   NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'SUCCEEDED')),
    created_by    BIGINT        REFERENCES app_user (id) ON DELETE SET NULL,
    created_at    TIMESTAMPTZ   NOT NULL DEFAULT now(),
    completed_at  TIMESTAMPTZ,
    CONSTRAINT refund_completed CHECK ((status = 'SUCCEEDED') = (completed_at IS NOT NULL))
);
CREATE INDEX refund_order_idx ON refund (order_id);

-- Which order lines a refund was for (optional; the amount is what counts).
CREATE TABLE refund_item (
    refund_id      BIGINT NOT NULL REFERENCES refund (id) ON DELETE CASCADE,
    order_item_id  BIGINT NOT NULL REFERENCES order_item (id) ON DELETE RESTRICT,
    quantity       INT    NOT NULL CHECK (quantity BETWEEN 1 AND 10),
    PRIMARY KEY (refund_id, order_item_id)
);

ALTER TABLE outbox_message DROP CONSTRAINT outbox_message_kind;
ALTER TABLE outbox_message ADD CONSTRAINT outbox_message_kind
    CHECK (kind IN ('EMAIL', 'PAYMENT_CANCEL', 'PAYMENT_REFUND', 'REFUND'));

-- Who sent each box.
ALTER TABLE shipment ADD COLUMN created_by BIGINT REFERENCES app_user (id) ON DELETE SET NULL;
