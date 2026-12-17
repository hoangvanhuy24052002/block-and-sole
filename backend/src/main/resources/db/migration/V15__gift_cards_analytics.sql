-- Phase 10b: e-gift cards (spec section 12), gift card as payment after tax (section 9), refund rows for
-- every refund so reports can count them by date, and indexes for the dashboard and analytics.

-- A gift card. The code is never stored: only its SHA-256 and the last four characters for display.
CREATE TABLE gift_card (
    id               BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    code_hash        CHAR(64)      NOT NULL UNIQUE,
    last4            CHAR(4)       NOT NULL,
    initial_amount   NUMERIC(12,2) NOT NULL CHECK (initial_amount > 0),
    balance          NUMERIC(12,2) NOT NULL CHECK (balance >= 0),
    currency         CHAR(3)       NOT NULL DEFAULT 'CAD',
    status           VARCHAR(10)   NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'DISABLED')),
    status_reason    VARCHAR(300),
    -- PURCHASE: bought online; ADMIN: issued by staff; REISSUE: replaces a card whose balance moved here.
    source           VARCHAR(10)   NOT NULL CHECK (source IN ('PURCHASE', 'ADMIN', 'REISSUE')),
    recipient_name   VARCHAR(60)   NOT NULL,
    recipient_email  VARCHAR(254)  NOT NULL,
    sender_name      VARCHAR(60),
    message          VARCHAR(300),
    replaces_id      BIGINT        REFERENCES gift_card (id) ON DELETE RESTRICT,
    created_by       BIGINT        REFERENCES app_user (id) ON DELETE SET NULL,
    version          BIGINT        NOT NULL DEFAULT 0,
    created_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT gift_card_disabled_reason CHECK (status = 'ACTIVE' OR status_reason IS NOT NULL)
);
CREATE INDEX gift_card_created_idx ON gift_card (created_at DESC);
CREATE INDEX gift_card_recipient_idx ON gift_card (lower(recipient_email));
CREATE INDEX gift_card_replaces_idx ON gift_card (replaces_id) WHERE replaces_id IS NOT NULL;

-- Every change to a balance, signed (+ adds, - takes). Append-only.
CREATE TABLE gift_card_transaction (
    id             BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    gift_card_id   BIGINT        NOT NULL REFERENCES gift_card (id) ON DELETE RESTRICT,
    kind           VARCHAR(12)   NOT NULL CHECK (kind IN
                       ('ISSUE', 'REDEEM', 'RELEASE', 'REFUND', 'TRANSFER_OUT', 'TRANSFER_IN')),
    amount         NUMERIC(12,2) NOT NULL CHECK (amount <> 0),
    balance_after  NUMERIC(12,2) NOT NULL CHECK (balance_after >= 0),
    order_id       BIGINT,
    note           VARCHAR(300),
    user_id        BIGINT        REFERENCES app_user (id) ON DELETE SET NULL,
    created_at     TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT gift_card_transaction_sign CHECK (
        (kind IN ('ISSUE', 'RELEASE', 'REFUND', 'TRANSFER_IN') AND amount > 0)
        OR (kind IN ('REDEEM', 'TRANSFER_OUT') AND amount < 0))
);
CREATE INDEX gift_card_transaction_card_idx ON gift_card_transaction (gift_card_id, id);
CREATE INDEX gift_card_transaction_order_idx ON gift_card_transaction (order_id) WHERE order_id IS NOT NULL;

CREATE FUNCTION gift_card_transaction_append_only() RETURNS trigger AS $$
BEGIN
    RAISE EXCEPTION 'gift_card_transaction is append-only';
END;
$$ LANGUAGE plpgsql;
CREATE TRIGGER gift_card_transaction_no_change BEFORE UPDATE OR DELETE ON gift_card_transaction
    FOR EACH ROW EXECUTE FUNCTION gift_card_transaction_append_only();

-- An e-gift card bought online. Paid by card only, no tax (a gift card is a payment method, not goods).
CREATE TABLE gift_card_purchase (
    id                  BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    purchase_number     VARCHAR(20)   NOT NULL UNIQUE CHECK (purchase_number ~ '^GC-[0-9A-Z]{8}$'),
    -- SHA-256 of the browser's random Idempotency-Key: a retry returns the same purchase, and only that
    -- browser can read the confirmation.
    request_key_hash    CHAR(64)      NOT NULL UNIQUE,
    user_id             BIGINT        REFERENCES app_user (id) ON DELETE SET NULL,
    buyer_name          VARCHAR(60)   NOT NULL,
    buyer_email         VARCHAR(254)  NOT NULL,
    recipient_name      VARCHAR(60)   NOT NULL,
    recipient_email     VARCHAR(254)  NOT NULL,
    message             VARCHAR(300),
    amount              NUMERIC(12,2) NOT NULL CHECK (amount BETWEEN 10 AND 500 AND amount = trunc(amount)),
    currency            CHAR(3)       NOT NULL DEFAULT 'CAD',
    status              VARCHAR(20)   NOT NULL DEFAULT 'AWAITING_PAYMENT' CHECK (status IN ('AWAITING_PAYMENT', 'PAID')),
    payment_status      VARCHAR(20)   NOT NULL DEFAULT 'PENDING' CHECK (payment_status IN ('PENDING', 'FAILED', 'PAID')),
    provider            VARCHAR(20),
    provider_ref        VARCHAR(100)  UNIQUE,
    gift_card_id        BIGINT        UNIQUE REFERENCES gift_card (id) ON DELETE RESTRICT,
    paid_at             TIMESTAMPTZ,
    created_at          TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT gift_card_purchase_paid CHECK ((status = 'PAID') = (gift_card_id IS NOT NULL AND paid_at IS NOT NULL))
);
CREATE INDEX gift_card_purchase_paid_idx ON gift_card_purchase (paid_at) WHERE paid_at IS NOT NULL;
CREATE INDEX gift_card_purchase_user_idx ON gift_card_purchase (user_id) WHERE user_id IS NOT NULL;

-- Gift card as payment on an order: what it covers; the card pays total - gift_card_amount.
ALTER TABLE customer_order
    ADD COLUMN gift_card_id     BIGINT        REFERENCES gift_card (id) ON DELETE RESTRICT,
    ADD COLUMN gift_card_amount NUMERIC(12,2) NOT NULL DEFAULT 0,
    ADD CONSTRAINT customer_order_gift_card CHECK (gift_card_amount >= 0 AND gift_card_amount <= total
        AND (gift_card_amount = 0 OR gift_card_id IS NOT NULL));
CREATE INDEX customer_order_gift_card_idx ON customer_order (gift_card_id) WHERE gift_card_id IS NOT NULL;
ALTER TABLE gift_card_transaction ADD CONSTRAINT gift_card_transaction_order_fk
    FOREIGN KEY (order_id) REFERENCES customer_order (id) ON DELETE RESTRICT;

-- Refunds: part may go back to the gift card (no provider call for that part). Full refunds from a
-- cancellation now get a row too (reason CANCELLED), so every refund has a date and an amount.
ALTER TABLE refund ALTER COLUMN payment_ref DROP NOT NULL;
ALTER TABLE refund ADD COLUMN gift_card_amount NUMERIC(12,2) NOT NULL DEFAULT 0;
ALTER TABLE refund ADD CONSTRAINT refund_gift_card CHECK (gift_card_amount >= 0 AND gift_card_amount <= amount
    AND (payment_ref IS NOT NULL OR gift_card_amount = amount));
ALTER TABLE refund DROP CONSTRAINT refund_reason_check;
ALTER TABLE refund ADD CONSTRAINT refund_reason_check CHECK (reason IN
    ('PRICE_ADJUSTMENT', 'DAMAGED', 'LATE_DELIVERY', 'MISSING_ITEM', 'GOODWILL', 'OTHER', 'CANCELLED'));
CREATE INDEX refund_created_idx ON refund (created_at);

-- Earlier full refunds (cancelled or late-paid orders) had no row: add one for what the rows don't cover.
INSERT INTO refund (order_id, payment_ref, amount, reason, note, status, created_at, completed_at)
SELECT o.id,
       (SELECT p.provider_ref FROM payment p WHERE p.order_id = o.id AND p.status IN ('SUCCEEDED', 'REFUND_PENDING', 'REFUNDED')
        ORDER BY p.id DESC LIMIT 1),
       o.refunded_total - COALESCE(r.done, 0), 'CANCELLED', 'Recorded from the order history (V15)', 'SUCCEEDED',
       COALESCE(o.cancelled_at, o.updated_at), COALESCE(o.cancelled_at, o.updated_at)
FROM customer_order o
LEFT JOIN (SELECT order_id, sum(amount) AS done FROM refund GROUP BY order_id) r ON r.order_id = o.id
WHERE o.refunded_total > COALESCE(r.done, 0)
  AND EXISTS (SELECT 1 FROM payment p WHERE p.order_id = o.id AND p.status IN ('SUCCEEDED', 'REFUND_PENDING', 'REFUNDED'));

-- Reports read paid orders by payment time.
CREATE INDEX customer_order_paid_idx ON customer_order (paid_at) WHERE paid_at IS NOT NULL;

-- Gift cards in the footer's Shop column.
INSERT INTO footer_link (column_key, label, href, position)
VALUES ('SHOP', 'Gift cards', '/gift-cards', 6);
