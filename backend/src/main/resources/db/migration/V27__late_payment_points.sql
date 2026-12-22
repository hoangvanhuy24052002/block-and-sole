-- An order that expired gives its points back; when its payment arrives late they are spent a second time (D144).
-- Checkout still spends an order's points once (no ref). The late spend has its own ref ('late:<order id>'),
-- which loyalty_transaction_ref keeps to once.
DROP INDEX loyalty_transaction_one_redeem;
CREATE UNIQUE INDEX loyalty_transaction_one_redeem ON loyalty_transaction (order_id) WHERE kind = 'REDEEM' AND ref IS NULL;
