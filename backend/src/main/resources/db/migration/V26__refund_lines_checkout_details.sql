-- Review fixes, group 1 (D143): refund amounts per order line, and checkouts whose details changed.

-- What each refund gave back for a line, so a later cancel or return subtracts it instead of refunding it twice.
ALTER TABLE refund_item ADD COLUMN amount NUMERIC(12,2) CHECK (amount >= 0);
-- Earlier refunds kept only a total: share it over their lines by value.
UPDATE refund_item ri
SET amount = round(r.amount * w.part, 2)
FROM refund r,
     (SELECT x.refund_id, x.order_item_id,
             COALESCE(oi.line_total / oi.quantity * x.quantity
                      / NULLIF(sum(oi.line_total / oi.quantity * x.quantity) OVER (PARTITION BY x.refund_id), 0), 0) AS part
      FROM refund_item x JOIN order_item oi ON oi.id = x.order_item_id) w
WHERE r.id = ri.refund_id AND w.refund_id = ri.refund_id AND w.order_item_id = ri.order_item_id;
-- Returns know the exact amount of each item (their total can include delivery).
UPDATE refund_item ri
SET amount = x.amount
FROM (SELECT rr.refund_id, i.order_item_id, sum(i.refund_amount) AS amount
      FROM return_item i JOIN return_request rr ON rr.id = i.return_id
      WHERE rr.refund_id IS NOT NULL AND i.refund_amount IS NOT NULL
      GROUP BY rr.refund_id, i.order_item_id) x
WHERE x.refund_id = ri.refund_id AND x.order_item_id = ri.order_item_id;
ALTER TABLE refund_item ALTER COLUMN amount SET NOT NULL;

-- SHA-256 of the details sent with a checkout key: the same key with other details is refused, never answered
-- with the order (or gift card purchase) made from the old ones. Null for requests from before this version.
ALTER TABLE checkout_request ADD COLUMN details_hash CHAR(64);
ALTER TABLE gift_card_purchase ADD COLUMN details_hash CHAR(64);

-- An unpaid order cancelled because the same customer started checkout again: left out of order lists.
ALTER TABLE customer_order ADD COLUMN replaced BOOLEAN NOT NULL DEFAULT FALSE;
