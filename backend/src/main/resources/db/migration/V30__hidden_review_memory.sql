-- A moderator's decision outlives the review (I27): when a customer deletes a hidden review, the decision waits here
-- and moves to the next review they write for the same product, so posting again doesn't put it back in the shop.
CREATE TABLE hidden_review_memory (
    product_id     BIGINT       NOT NULL REFERENCES product (id) ON DELETE CASCADE,
    user_id        BIGINT       NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    hidden_reason  VARCHAR(300) NOT NULL,
    moderated_by   BIGINT       REFERENCES app_user (id) ON DELETE SET NULL,
    moderated_at   TIMESTAMPTZ,
    PRIMARY KEY (product_id, user_id)
);
CREATE INDEX hidden_review_memory_user_idx ON hidden_review_memory (user_id);
CREATE INDEX hidden_review_memory_moderator_idx ON hidden_review_memory (moderated_by) WHERE moderated_by IS NOT NULL;
