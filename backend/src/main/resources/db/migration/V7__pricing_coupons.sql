-- Phase 5a: tax table, coupons and delivery prices (spec sections 9 and 12).

-- Sales tax by province and tax type, with effective dates so a rate change never alters old
-- orders and can be entered ahead of time. An accountant must verify every rate before launch.
CREATE TABLE tax_rate (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    province        CHAR(2)       NOT NULL CHECK (province IN
                        ('AB', 'BC', 'MB', 'NB', 'NL', 'NS', 'NT', 'NU', 'ON', 'PE', 'QC', 'SK', 'YT')),
    tax_type        VARCHAR(5)    NOT NULL CHECK (tax_type IN ('GST', 'PST', 'HST', 'QST')),
    -- A fraction: 0.05000 is 5%; QST needs five decimals (9.975%).
    rate            NUMERIC(7,5)  NOT NULL CHECK (rate >= 0 AND rate < 1),
    effective_from  DATE          NOT NULL,
    effective_to    DATE,
    created_at      TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT tax_rate_dates CHECK (effective_to IS NULL OR effective_to > effective_from),
    CONSTRAINT tax_rate_unique UNIQUE (province, tax_type, effective_from)
);

INSERT INTO tax_rate (province, tax_type, rate, effective_from) VALUES
    ('AB', 'GST', 0.05, '2008-01-01'), ('NT', 'GST', 0.05, '2008-01-01'),
    ('NU', 'GST', 0.05, '2008-01-01'), ('YT', 'GST', 0.05, '2008-01-01'),
    ('BC', 'GST', 0.05, '2008-01-01'), ('BC', 'PST', 0.07, '2013-04-01'),
    ('MB', 'GST', 0.05, '2008-01-01'), ('MB', 'PST', 0.07, '2019-07-01'),
    ('SK', 'GST', 0.05, '2008-01-01'), ('SK', 'PST', 0.06, '2017-03-23'),
    ('QC', 'GST', 0.05, '2008-01-01'), ('QC', 'QST', 0.09975, '2013-01-01'),
    ('ON', 'HST', 0.13, '2010-07-01'),
    ('NS', 'HST', 0.14, '2025-04-01'),
    ('NB', 'HST', 0.15, '2016-07-01'), ('NL', 'HST', 0.15, '2016-07-01'), ('PE', 'HST', 0.15, '2016-10-01');

-- A tax type that does not apply to a tax category in a province, e.g. BC PST on children's footwear.
CREATE TABLE tax_exemption (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    province        CHAR(2)       NOT NULL,
    tax_type        VARCHAR(5)    NOT NULL CHECK (tax_type IN ('GST', 'PST', 'HST', 'QST')),
    tax_category    VARCHAR(30)   NOT NULL CHECK (tax_category IN
                        ('FOOTWEAR_ADULT', 'FOOTWEAR_CHILD', 'APPAREL_ADULT', 'APPAREL_CHILD', 'ACCESSORY', 'GIFT_CARD')),
    effective_from  DATE          NOT NULL,
    effective_to    DATE,
    note            VARCHAR(300)  NOT NULL,
    created_at      TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT tax_exemption_dates CHECK (effective_to IS NULL OR effective_to > effective_from),
    CONSTRAINT tax_exemption_unique UNIQUE (province, tax_type, tax_category, effective_from)
);

INSERT INTO tax_exemption (province, tax_type, tax_category, effective_from, note) VALUES
    ('BC', 'PST', 'FOOTWEAR_CHILD', '2013-04-01', 'BC PST exemption for children''s footwear (spec section 9)');

-- Delivery prices (spec section 9), edited in admin in Phase 10.
INSERT INTO setting (setting_key, value, description, is_public) VALUES
    ('shipping.standard-price',  '9.99',  'Standard delivery price in CAD', TRUE),
    ('shipping.free-threshold',  '99.00', 'Standard delivery is free at this merchandise total or more, after discounts', TRUE),
    ('shipping.express-price',   '19.99', 'Express delivery price in CAD', TRUE),
    ('shipping.pickup-price',    '0.00',  'Store pickup price in CAD', TRUE);

-- Coupons (spec section 12). Codes are stored upper case. Usage is counted in times_used with a
-- conditional update, so the total limit holds under simultaneous checkouts.
CREATE TABLE coupon (
    id                  BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    code                VARCHAR(40)   NOT NULL UNIQUE CHECK (code ~ '^[A-Z0-9][A-Z0-9-]{2,39}$'),
    description         VARCHAR(200)  NOT NULL,
    type                VARCHAR(20)   NOT NULL CHECK (type IN
                            ('PERCENT', 'FIXED', 'FREE_SHIPPING', 'BUY_X_GET_Y')),
    -- PERCENT: percent off; FIXED: dollars off; BUY_X_GET_Y: percent off the free items (100 = free).
    value               NUMERIC(12,2) NOT NULL DEFAULT 0 CHECK (value >= 0),
    buy_quantity        INT           CHECK (buy_quantity > 0),
    get_quantity        INT           CHECK (get_quantity > 0),
    starts_at           TIMESTAMPTZ,
    ends_at             TIMESTAMPTZ,
    total_limit         INT           CHECK (total_limit > 0),
    per_customer_limit  INT           CHECK (per_customer_limit > 0),
    min_spend           NUMERIC(12,2) NOT NULL DEFAULT 0 CHECK (min_spend >= 0),
    first_order_only    BOOLEAN       NOT NULL DEFAULT FALSE,
    members_only        BOOLEAN       NOT NULL DEFAULT FALSE,
    include_releases    BOOLEAN       NOT NULL DEFAULT FALSE,
    -- May be combined with automatic promotions (Phase 10). Never with another coupon.
    stackable           BOOLEAN       NOT NULL DEFAULT FALSE,
    active              BOOLEAN       NOT NULL DEFAULT TRUE,
    times_used          INT           NOT NULL DEFAULT 0 CHECK (times_used >= 0),
    version             BIGINT        NOT NULL DEFAULT 0,
    created_at          TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT coupon_dates CHECK (ends_at IS NULL OR starts_at IS NULL OR ends_at > starts_at),
    CONSTRAINT coupon_limit CHECK (total_limit IS NULL OR times_used <= total_limit),
    CONSTRAINT coupon_percent CHECK (type NOT IN ('PERCENT', 'BUY_X_GET_Y') OR (value > 0 AND value <= 100)),
    CONSTRAINT coupon_fixed CHECK (type <> 'FIXED' OR value > 0),
    CONSTRAINT coupon_bxgy CHECK ((type = 'BUY_X_GET_Y') = (buy_quantity IS NOT NULL AND get_quantity IS NOT NULL))
);

-- Items a coupon is limited to (included) or never applies to (excluded). No included rows: everything.
CREATE TABLE coupon_target (
    id           BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    coupon_id    BIGINT       NOT NULL REFERENCES coupon (id) ON DELETE CASCADE,
    target_type  VARCHAR(10)  NOT NULL CHECK (target_type IN ('PRODUCT', 'BRAND', 'CATEGORY')),
    target_id    BIGINT       NOT NULL,
    excluded     BOOLEAN      NOT NULL DEFAULT FALSE,
    CONSTRAINT coupon_target_unique UNIQUE (coupon_id, target_type, target_id)
);

-- One use of a coupon by a checkout. CLAIMED while payment is open, REDEEMED once paid, RELEASED when
-- the checkout fails or expires (usage restored). The customer is an account or, for guests, the
-- SHA-256 of the lower-cased email, so per-customer limits work without storing the address twice.
CREATE TABLE coupon_redemption (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    coupon_id       BIGINT        NOT NULL REFERENCES coupon (id) ON DELETE RESTRICT,
    user_id         BIGINT        REFERENCES app_user (id) ON DELETE SET NULL,
    email_hash      CHAR(64)      NOT NULL CHECK (email_hash ~ '^[0-9a-f]{64}$'),
    reference       VARCHAR(100)  NOT NULL UNIQUE,
    status          VARCHAR(10)   NOT NULL DEFAULT 'CLAIMED' CHECK (status IN ('CLAIMED', 'REDEEMED', 'RELEASED')),
    created_at      TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ   NOT NULL DEFAULT now()
);
CREATE INDEX coupon_redemption_coupon_idx ON coupon_redemption (coupon_id, email_hash) WHERE status <> 'RELEASED';
CREATE INDEX coupon_redemption_user_idx ON coupon_redemption (user_id) WHERE user_id IS NOT NULL;

-- The coupon a bag carries until checkout. Removed with the coupon.
ALTER TABLE cart ADD COLUMN coupon_id BIGINT REFERENCES coupon (id) ON DELETE SET NULL;
CREATE INDEX cart_coupon_idx ON cart (coupon_id) WHERE coupon_id IS NOT NULL;
