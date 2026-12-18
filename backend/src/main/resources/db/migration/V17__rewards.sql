-- Phase 12: Block & Sole Rewards (spec section 16). A points account per customer, an append-only ledger,
-- points spent at checkout, member levels on offers, the homepage invitation and the program's settings.

-- One row per customer who has ever had points. The balance is the sum of the ledger; it is changed only
-- together with a ledger row, under a row lock, so two checkouts can never spend the same points.
CREATE TABLE loyalty_account (
    user_id           BIGINT       PRIMARY KEY REFERENCES app_user (id) ON DELETE RESTRICT,
    balance           INT          NOT NULL DEFAULT 0 CHECK (balance >= 0),
    -- Last time points were earned or spent; points expire after a stretch with neither (D79).
    last_activity_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- Every change to a balance, signed. Append-only. {@code spend} is the change to the customer's level
-- spend (merchandise after discounts): set on EARN (+) and EARN_REVERSAL (-) only.
CREATE TABLE loyalty_transaction (
    id             BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id        BIGINT        NOT NULL REFERENCES loyalty_account (user_id) ON DELETE RESTRICT,
    kind           VARCHAR(16)   NOT NULL CHECK (kind IN ('EARN', 'EARN_REVERSAL', 'REDEEM', 'REDEEM_RETURN',
                       'SIGNUP', 'BIRTHDAY', 'REVIEW', 'ADJUST', 'EXPIRE')),
    points         INT           NOT NULL,
    balance_after  INT           NOT NULL CHECK (balance_after >= 0),
    spend          NUMERIC(12,2) NOT NULL DEFAULT 0,
    order_id       BIGINT        REFERENCES customer_order (id) ON DELETE RESTRICT,
    -- Makes one-off bonuses happen once: 'birthday:2026', 'review:<product id>'.
    ref            VARCHAR(60),
    -- Shown to the customer in their points history.
    note           VARCHAR(300),
    created_by     BIGINT        REFERENCES app_user (id) ON DELETE SET NULL,
    created_at     TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT loyalty_transaction_change CHECK (points <> 0 OR spend <> 0),
    CONSTRAINT loyalty_transaction_sign CHECK (
        (kind IN ('EARN', 'REDEEM_RETURN', 'SIGNUP', 'BIRTHDAY', 'REVIEW') AND points >= 0 AND spend >= 0)
        OR (kind IN ('EARN_REVERSAL', 'REDEEM', 'EXPIRE') AND points <= 0 AND spend <= 0)
        OR (kind = 'ADJUST' AND points <> 0 AND spend = 0)),
    CONSTRAINT loyalty_transaction_spend CHECK (spend = 0 OR kind IN ('EARN', 'EARN_REVERSAL')),
    CONSTRAINT loyalty_transaction_order CHECK (
        (order_id IS NOT NULL) = (kind IN ('EARN', 'EARN_REVERSAL', 'REDEEM', 'REDEEM_RETURN')))
);
CREATE INDEX loyalty_transaction_user_idx ON loyalty_transaction (user_id, id DESC);
CREATE INDEX loyalty_transaction_order_idx ON loyalty_transaction (order_id) WHERE order_id IS NOT NULL;
-- Points for an order are posted once; the sign-up bonus once; each ref once per customer.
CREATE UNIQUE INDEX loyalty_transaction_one_earn ON loyalty_transaction (order_id) WHERE kind = 'EARN';
CREATE UNIQUE INDEX loyalty_transaction_one_redeem ON loyalty_transaction (order_id) WHERE kind = 'REDEEM';
CREATE UNIQUE INDEX loyalty_transaction_one_signup ON loyalty_transaction (user_id) WHERE kind = 'SIGNUP';
CREATE UNIQUE INDEX loyalty_transaction_ref ON loyalty_transaction (user_id, ref) WHERE ref IS NOT NULL;

CREATE FUNCTION loyalty_transaction_append_only() RETURNS trigger AS $$
BEGIN
    RAISE EXCEPTION 'loyalty_transaction is append-only';
END;
$$ LANGUAGE plpgsql;
CREATE TRIGGER loyalty_transaction_no_update BEFORE UPDATE OR DELETE ON loyalty_transaction
    FOR EACH ROW EXECUTE FUNCTION loyalty_transaction_append_only();

-- Points chosen in the bag, and on the order: how many were spent and what they took off (step 3 of
-- the calculation order, before delivery and tax). The discount is part of each line's discount too.
ALTER TABLE cart ADD COLUMN reward_points INT NOT NULL DEFAULT 0 CHECK (reward_points >= 0);
ALTER TABLE customer_order
    ADD COLUMN reward_points INT NOT NULL DEFAULT 0 CHECK (reward_points >= 0),
    ADD COLUMN reward_discount NUMERIC(12,2) NOT NULL DEFAULT 0 CHECK (reward_discount >= 0),
    ADD CONSTRAINT customer_order_reward CHECK ((reward_points = 0) = (reward_discount = 0));

-- Member offers (D80): a promotion or code can be kept for a level and up, and a promotion can open early
-- for a level and up ("early sale access").
ALTER TABLE promotion
    ADD COLUMN min_level VARCHAR(10) CHECK (min_level IN ('STARTER', 'STREET', 'GOLD', 'ELITE')),
    ADD COLUMN early_level VARCHAR(10) CHECK (early_level IN ('STARTER', 'STREET', 'GOLD', 'ELITE')),
    ADD COLUMN early_starts_at TIMESTAMPTZ,
    ADD CONSTRAINT promotion_early_access CHECK ((early_level IS NULL) = (early_starts_at IS NULL)
        AND (early_starts_at IS NULL OR (starts_at IS NOT NULL AND early_starts_at < starts_at)));
ALTER TABLE coupon
    ADD COLUMN min_level VARCHAR(10) CHECK (min_level IN ('STARTER', 'STREET', 'GOLD', 'ELITE'));

-- The homepage rewards invitation (spec section 8): one section, edited and hidden like the product lists.
ALTER TABLE content_section DROP CONSTRAINT content_section_type;
ALTER TABLE content_section ADD CONSTRAINT content_section_type CHECK (section_type IN
    ('HERO', 'EDITORIAL', 'BANNER', 'NEW_ARRIVALS', 'CATEGORIES', 'TRENDING', 'UPCOMING', 'BRANDS', 'SALE', 'REWARDS'));
INSERT INTO content_section (section_key, section_type, position, headline, body) VALUES
    ('rewards-invitation', 'REWARDS', 28, 'Block & Sole Rewards',
     'Earn points on every pair, move up a level as you shop, and spend points on your next order.')
ON CONFLICT (section_key) DO NOTHING;

-- The program's values, edited on the admin Settings screen (spec section 16: all values configurable).
INSERT INTO setting (setting_key, value, description, is_public) VALUES
    ('rewards.points-per-dollar.starter', '10',   'Points per $1 at Starter', TRUE),
    ('rewards.points-per-dollar.street',  '12',   'Points per $1 at Street Member', TRUE),
    ('rewards.points-per-dollar.gold',    '14',   'Points per $1 at Gold Sole', TRUE),
    ('rewards.points-per-dollar.elite',   '16',   'Points per $1 at Elite Collector', TRUE),
    ('rewards.spend.street',              '250',  'Spend in 12 months (dollars) to reach Street Member', TRUE),
    ('rewards.spend.gold',                '600',  'Spend in 12 months (dollars) to reach Gold Sole', TRUE),
    ('rewards.spend.elite',               '1200', 'Spend in 12 months (dollars) to reach Elite Collector', TRUE),
    ('rewards.redeem-points',             '1000', 'Points in one reward step', TRUE),
    ('rewards.redeem-value',              '5.00', 'What one reward step takes off an order', TRUE),
    ('rewards.redeem-max-percent',        '50',   'Most of the merchandise (after discounts) points can pay, in percent', TRUE),
    ('rewards.bonus.signup',              '500',  'Points for joining, once the email is confirmed', TRUE),
    ('rewards.bonus.birthday',            '1000', 'Points in the birthday month', TRUE),
    ('rewards.bonus.review',              '100',  'Points for a review of a product the customer bought', TRUE),
    ('rewards.bonus.review-monthly-limit','5',    'Most reviews a month that earn points', TRUE),
    ('rewards.expiry-months',             '12',   'Months without earning or spending after which points expire', TRUE)
ON CONFLICT (setting_key) DO NOTHING;
