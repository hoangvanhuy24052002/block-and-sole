-- Phase 11: returns and exchanges (spec sections 11 and 15).
-- A return is its own record with its own status and history; it never reuses the order status.
-- An exchange is a return plus a linked replacement order (same shoe, another size, no charge).

CREATE TABLE return_request (
    id                    BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    -- RT- plus 8 random characters: what the customer writes on the parcel or shows at the counter.
    return_number         VARCHAR(20)   NOT NULL UNIQUE CHECK (return_number ~ '^RT-[0-9A-Z]{8}$'),
    order_id              BIGINT        NOT NULL REFERENCES customer_order (id) ON DELETE RESTRICT,
    user_id               BIGINT        REFERENCES app_user (id) ON DELETE SET NULL,
    type                  VARCHAR(10)   NOT NULL CHECK (type IN ('RETURN', 'EXCHANGE')),
    -- How the items come back: by mail at the customer's cost, or dropped off at any store.
    method                VARCHAR(10)   NOT NULL CHECK (method IN ('MAIL', 'STORE')),
    reason                VARCHAR(30)   NOT NULL CHECK (reason IN
                              ('TOO_SMALL', 'TOO_BIG', 'CHANGED_MIND', 'NOT_AS_DESCRIBED', 'DAMAGED', 'WRONG_ITEM', 'OTHER')),
    comment               VARCHAR(500),
    status                VARCHAR(20)   NOT NULL DEFAULT 'REQUESTED' CHECK (status IN
                              ('REQUESTED', 'APPROVED', 'REJECTED', 'RECEIVED', 'COMPLETED')),
    -- Shown to the customer when staff reject the request.
    decision_note         VARCHAR(300),
    received_location_id  BIGINT        REFERENCES location (id) ON DELETE RESTRICT,
    refund_id             BIGINT        REFERENCES refund (id) ON DELETE RESTRICT,
    refund_amount         NUMERIC(12,2) CHECK (refund_amount >= 0),
    -- The delivery charge goes back only when the reason is our fault, and once per order.
    delivery_refunded     BOOLEAN       NOT NULL DEFAULT FALSE,
    replacement_order_id  BIGINT        UNIQUE REFERENCES customer_order (id) ON DELETE RESTRICT,
    version               BIGINT        NOT NULL DEFAULT 0,
    created_at            TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at            TIMESTAMPTZ   NOT NULL DEFAULT now(),
    approved_at           TIMESTAMPTZ,
    received_at           TIMESTAMPTZ,
    completed_at          TIMESTAMPTZ,
    CONSTRAINT return_rejected_note CHECK (status <> 'REJECTED' OR decision_note IS NOT NULL),
    CONSTRAINT return_received_where CHECK (status NOT IN ('RECEIVED', 'COMPLETED') OR received_location_id IS NOT NULL),
    CONSTRAINT return_exchange_order CHECK (type = 'EXCHANGE' OR replacement_order_id IS NULL)
);
CREATE INDEX return_request_order_idx ON return_request (order_id);
CREATE INDEX return_request_user_idx ON return_request (user_id, created_at DESC) WHERE user_id IS NOT NULL;
CREATE INDEX return_request_status_idx ON return_request (status, created_at);
CREATE INDEX return_request_created_idx ON return_request (created_at);
CREATE INDEX return_request_location_idx ON return_request (received_location_id) WHERE received_location_id IS NOT NULL;
CREATE INDEX return_request_refund_idx ON return_request (refund_id) WHERE refund_id IS NOT NULL;

-- The units coming back. For an exchange, the size wanted instead (same colourway).
CREATE TABLE return_item (
    id                    BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    return_id             BIGINT        NOT NULL REFERENCES return_request (id) ON DELETE CASCADE,
    order_item_id         BIGINT        NOT NULL REFERENCES order_item (id) ON DELETE RESTRICT,
    quantity              INT           NOT NULL CHECK (quantity BETWEEN 1 AND 10),
    exchange_variant_id   BIGINT        REFERENCES product_variant (id) ON DELETE RESTRICT,
    exchange_size_label   VARCHAR(20),
    -- Set when the parcel is inspected. SELLABLE goes back in stock (movement RETURNED); NOT_SELLABLE
    -- is accepted but never becomes sellable stock; REFUSED goes back to the customer (worn, not ours, missing).
    condition             VARCHAR(20)   CHECK (condition IN ('SELLABLE', 'NOT_SELLABLE', 'REFUSED')),
    inspection_note       VARCHAR(300),
    -- What staff refunded for these units (may be less than paid, with a note).
    refund_amount         NUMERIC(12,2) CHECK (refund_amount >= 0),
    refund_note           VARCHAR(300),
    CONSTRAINT return_item_unique UNIQUE (return_id, order_item_id),
    CONSTRAINT return_item_exchange CHECK ((exchange_variant_id IS NULL) = (exchange_size_label IS NULL)),
    CONSTRAINT return_item_refused_note CHECK (condition IS DISTINCT FROM 'REFUSED' OR inspection_note IS NOT NULL)
);
CREATE INDEX return_item_order_item_idx ON return_item (order_item_id);
CREATE INDEX return_item_variant_idx ON return_item (exchange_variant_id) WHERE exchange_variant_id IS NOT NULL;

-- Every status change, with who made it (NULL: the customer or the system).
CREATE TABLE return_status_history (
    id           BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    return_id    BIGINT        NOT NULL REFERENCES return_request (id) ON DELETE CASCADE,
    from_status  VARCHAR(20),
    to_status    VARCHAR(20)   NOT NULL,
    note         VARCHAR(300),
    user_id      BIGINT        REFERENCES app_user (id) ON DELETE SET NULL,
    created_at   TIMESTAMPTZ   NOT NULL DEFAULT now()
);
CREATE INDEX return_status_history_return_idx ON return_status_history (return_id, created_at);
CREATE INDEX return_status_history_user_idx ON return_status_history (user_id) WHERE user_id IS NOT NULL;

-- A replacement order points back at its exchange. It is free, and waits until the return is received.
ALTER TABLE customer_order ADD COLUMN exchange_return_id BIGINT UNIQUE REFERENCES return_request (id) ON DELETE RESTRICT;
ALTER TABLE customer_order ADD COLUMN held_for_return BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE customer_order ADD CONSTRAINT customer_order_hold CHECK (NOT held_for_return OR exchange_return_id IS NOT NULL);

-- Single items cancelled before packing (staff, or an exchange item refused at inspection; D41 follow-up).
ALTER TABLE order_item ADD COLUMN cancelled_quantity INT NOT NULL DEFAULT 0;
ALTER TABLE order_item ADD CONSTRAINT order_item_cancelled CHECK (cancelled_quantity >= 0 AND cancelled_quantity <= quantity);

-- Refunds for returned items and for cancelled single items.
ALTER TABLE refund DROP CONSTRAINT refund_reason_check;
ALTER TABLE refund ADD CONSTRAINT refund_reason_check CHECK (reason IN
    ('PRICE_ADJUSTMENT', 'DAMAGED', 'LATE_DELIVERY', 'MISSING_ITEM', 'GOODWILL', 'OTHER', 'CANCELLED',
     'RETURN', 'ITEM_CANCELLED'));

-- Store staff receive returns dropped off at their store.
INSERT INTO permission (code, description) VALUES
    ('returns.receive', 'Receive and inspect returns dropped off at the assigned store');
INSERT INTO role_permission (role_code, permission_code) VALUES
    ('STAFF', 'returns.receive'), ('ORDER_MANAGER', 'returns.receive'), ('ADMIN', 'returns.receive');

-- The returns policy names how items come back (owner's choices, D74). Still a draft for legal review.
UPDATE content_page SET body = '## Our promise
You can return unworn items in their original condition within 30 days of delivery or pickup.

## How to return
Start a return from your order page, or from Track an order if you checked out as a guest. Choose the items and tell us why.
Once we approve it, either mail the items back at your own cost with your return number on the parcel, or bring them to any Block & Sole store for free.

## Exchanges
You can exchange a pair for another size of the same shoe. We hold the new size when we approve the exchange and send it once your pair reaches us. There is no charge.

## Refunds
We refund what you paid for each item, with its share of tax, once we have received and checked the items. The delivery charge is refunded only when the item was damaged, faulty or not what you ordered. There is no restocking fee.
Refunds go back to the original payment method: card first, then gift card.

## Final sale
Gift cards are final sale.', legal_reviewed = FALSE, version = version + 1, updated_at = now()
WHERE slug = 'returns' AND body LIKE '## Our promise%';
