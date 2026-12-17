-- Phase 10a: automatic promotions, editable homepage sections, FAQ, footer links, policy pages and more
-- store settings (spec sections 8, 9, 12 and 14).

-- Automatic promotions: the same rules as coupons, applied without a code. At most one applies to an order
-- (the one that saves the customer the most), before the coupon (spec section 9).
CREATE TABLE promotion (
    id                  BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    -- Shown to shoppers in the bag, at checkout and on the order.
    name                VARCHAR(80)   NOT NULL CHECK (length(btrim(name)) > 0),
    -- Staff note; never shown to shoppers.
    description         VARCHAR(200),
    type                VARCHAR(20)   NOT NULL CHECK (type IN ('PERCENT', 'FIXED', 'FREE_SHIPPING', 'BUY_X_GET_Y')),
    value               NUMERIC(12,2) NOT NULL DEFAULT 0 CHECK (value >= 0),
    buy_quantity        INT           CHECK (buy_quantity > 0),
    get_quantity        INT           CHECK (get_quantity > 0),
    starts_at           TIMESTAMPTZ,
    ends_at             TIMESTAMPTZ,
    min_spend           NUMERIC(12,2) NOT NULL DEFAULT 0 CHECK (min_spend >= 0),
    members_only        BOOLEAN       NOT NULL DEFAULT FALSE,
    include_releases    BOOLEAN       NOT NULL DEFAULT FALSE,
    active              BOOLEAN       NOT NULL DEFAULT TRUE,
    version             BIGINT        NOT NULL DEFAULT 0,
    created_at          TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT promotion_dates CHECK (ends_at IS NULL OR starts_at IS NULL OR ends_at > starts_at),
    CONSTRAINT promotion_percent CHECK (type NOT IN ('PERCENT', 'BUY_X_GET_Y') OR (value > 0 AND value <= 100)),
    CONSTRAINT promotion_fixed CHECK (type <> 'FIXED' OR value > 0),
    CONSTRAINT promotion_bxgy CHECK ((type = 'BUY_X_GET_Y') = (buy_quantity IS NOT NULL AND get_quantity IS NOT NULL))
);
CREATE INDEX promotion_live_idx ON promotion (starts_at, ends_at) WHERE active;

CREATE TABLE promotion_target (
    id            BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    promotion_id  BIGINT       NOT NULL REFERENCES promotion (id) ON DELETE CASCADE,
    target_type   VARCHAR(10)  NOT NULL CHECK (target_type IN ('PRODUCT', 'BRAND', 'CATEGORY')),
    target_id     BIGINT       NOT NULL,
    excluded      BOOLEAN      NOT NULL DEFAULT FALSE,
    CONSTRAINT promotion_target_unique UNIQUE (promotion_id, target_type, target_id)
);

-- The promotion an order got, copied so a later edit never changes the order. `discount` stays the total of
-- promotion and coupon; promotion_discount is the promotion's part of it.
ALTER TABLE customer_order ADD COLUMN promotion_id BIGINT REFERENCES promotion (id) ON DELETE RESTRICT;
ALTER TABLE customer_order ADD COLUMN promotion_name VARCHAR(80);
ALTER TABLE customer_order ADD COLUMN promotion_discount NUMERIC(12,2) NOT NULL DEFAULT 0;
ALTER TABLE customer_order ADD CONSTRAINT customer_order_promotion
    CHECK (promotion_discount >= 0 AND promotion_discount <= discount AND (promotion_id IS NULL OR promotion_name IS NOT NULL));
CREATE INDEX customer_order_promotion_idx ON customer_order (promotion_id) WHERE promotion_id IS NOT NULL;
CREATE INDEX coupon_redemption_coupon_status_idx ON coupon_redemption (coupon_id, status);

-- Homepage sections: campaign blocks (HERO, EDITORIAL, BANNER) and the live product rails, all ordered,
-- scheduled and hidden from the admin. HERO and each rail exist at most once.
ALTER TABLE content_section DROP CONSTRAINT content_section_section_type_check;
ALTER TABLE content_section ADD CONSTRAINT content_section_type CHECK (section_type IN
    ('HERO', 'EDITORIAL', 'BANNER', 'NEW_ARRIVALS', 'CATEGORIES', 'TRENDING', 'UPCOMING', 'BRANDS', 'SALE'));
CREATE UNIQUE INDEX content_section_single_type ON content_section (section_type)
    WHERE section_type NOT IN ('EDITORIAL', 'BANNER');

INSERT INTO content_section (section_key, section_type, position, headline, body) VALUES
    ('rail-new-arrivals', 'NEW_ARRIVALS', 5,  'New arrivals', NULL),
    ('rail-categories',   'CATEGORIES',   7,  'Shop by category', NULL),
    ('rail-trending',     'TRENDING',     12, 'Trending now', 'Picked by our team this week.'),
    ('rail-upcoming',     'UPCOMING',     14, 'Upcoming releases', NULL),
    ('rail-brands',       'BRANDS',       16, 'Featured brands', NULL),
    ('rail-sale',         'SALE',         30, 'Special offers', NULL)
ON CONFLICT (section_key) DO NOTHING;

-- Questions and answers for the public FAQ page. Answers are plain text; blank lines start paragraphs.
CREATE TABLE faq_entry (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    topic       VARCHAR(20)   NOT NULL CHECK (topic IN
                    ('ORDERS', 'SHIPPING', 'PAYMENT', 'RETURNS', 'SIZING', 'PRODUCTS', 'ACCOUNT')),
    question    VARCHAR(200)  NOT NULL CHECK (length(btrim(question)) > 0),
    answer      VARCHAR(4000) NOT NULL CHECK (length(btrim(answer)) > 0),
    position    INT           NOT NULL DEFAULT 0,
    visible     BOOLEAN       NOT NULL DEFAULT TRUE,
    version     BIGINT        NOT NULL DEFAULT 0,
    created_at  TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ   NOT NULL DEFAULT now()
);
CREATE INDEX faq_entry_topic_idx ON faq_entry (topic, position);

INSERT INTO faq_entry (topic, question, answer, position) VALUES
    ('ORDERS', 'How do I track my order?',
     'Signed in? Open Account, then Orders, to see each step and your tracking links. Checked out as a guest? Use Track an order with your order number and the email address you used.', 0),
    ('ORDERS', 'Can I cancel my order?',
     'You can cancel the whole order from its page until we pack it. If you already paid, we refund the full amount to your original payment method. Once an order is packed it can no longer be cancelled.', 1),
    ('SHIPPING', 'How much is delivery?',
     'Standard delivery is $9.99, and free on orders of $99 or more after discounts. Express delivery is $19.99. Pickup in store is free.', 0),
    ('SHIPPING', 'Do you deliver outside Canada?',
     'Not yet. We deliver to addresses in Canada only, and prices are in Canadian dollars.', 1),
    ('SHIPPING', 'How does pickup in store work?',
     'Choose pickup in store at checkout. We email you when your order is ready. Bring photo ID: we check it before we hand the order over.', 2),
    ('PAYMENT', 'Which payment methods do you accept?',
     'You can pay with the cards and payment methods shown at checkout. Payments are handled by our payment provider, and your card details never reach our servers.', 0),
    ('PAYMENT', 'How do promo codes work?',
     'Enter one code in your bag. One code can be used per order, and some codes have a minimum spend or apply only to certain items. Automatic offers are added for you, with their name shown in your bag.', 1),
    ('RETURNS', 'What is your return policy?',
     'You can return unworn items within 30 days of delivery. Read our returns policy for the details.', 0),
    ('SIZING', 'How do I find my size?',
     'Use the size guide on any product page, or the Size guide page. It converts US, UK, EU and centimetre sizes.', 0),
    ('ACCOUNT', 'Do I need an account to order?',
     'No. You can check out as a guest. An account lets you follow your orders, save addresses and keep a wishlist.', 0),
    ('ACCOUNT', 'How do I reset my password?',
     'Choose "Forgot password" on the sign-in page and we will email you a link. The link works once and expires after a short time.', 1);

-- Footer links in three columns. Links are store paths ("/sale") or https addresses.
CREATE TABLE footer_link (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    column_key  VARCHAR(10)   NOT NULL CHECK (column_key IN ('SHOP', 'HELP', 'ABOUT')),
    label       VARCHAR(40)   NOT NULL CHECK (length(btrim(label)) > 0),
    href        VARCHAR(300)  NOT NULL CHECK (href ~ '^/[A-Za-z0-9/_?=&.-]*$' OR href ~ '^https://[^\s<>"]+$'),
    position    INT           NOT NULL DEFAULT 0,
    visible     BOOLEAN       NOT NULL DEFAULT TRUE,
    version     BIGINT        NOT NULL DEFAULT 0,
    created_at  TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ   NOT NULL DEFAULT now()
);
CREATE INDEX footer_link_column_idx ON footer_link (column_key, position);

INSERT INTO footer_link (column_key, label, href, position) VALUES
    ('SHOP', 'New arrivals', '/new-arrivals', 0),
    ('SHOP', 'Men', '/men', 1),
    ('SHOP', 'Women', '/women', 2),
    ('SHOP', 'Kids', '/kids', 3),
    ('SHOP', 'Sale', '/sale', 4),
    ('SHOP', 'Brands A–Z', '/brands', 5),
    ('HELP', 'Track an order', '/track-order', 0),
    ('HELP', 'FAQ', '/help/faq', 1),
    ('HELP', 'Shipping', '/help/shipping', 2),
    ('HELP', 'Returns', '/help/returns', 3),
    ('HELP', 'Size guide', '/size-guide', 4),
    ('ABOUT', 'Privacy', '/help/privacy', 0),
    ('ABOUT', 'Terms of sale', '/help/terms', 1);

-- Policy pages edited in Settings. Bodies are plain text: "## " starts a heading, "- " a list item.
-- They show "DRAFT: needs legal review" until someone with settings access marks them reviewed.
CREATE TABLE content_page (
    slug            VARCHAR(30)   PRIMARY KEY CHECK (slug IN ('shipping', 'returns', 'privacy', 'terms')),
    title           VARCHAR(80)   NOT NULL CHECK (length(btrim(title)) > 0),
    body            VARCHAR(20000) NOT NULL CHECK (length(btrim(body)) > 0),
    legal_reviewed  BOOLEAN       NOT NULL DEFAULT FALSE,
    version         BIGINT        NOT NULL DEFAULT 0,
    created_at      TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ   NOT NULL DEFAULT now()
);

INSERT INTO content_page (slug, title, body) VALUES
    ('shipping', 'Shipping', '## Where we deliver
We deliver to addresses in Canada. Prices are in Canadian dollars.

## Delivery options
- Standard delivery: $9.99, free on orders of $99 or more after discounts.
- Express delivery: $19.99.
- Pickup in store: free. We email you when your order is ready.

## Tracking
When your order ships we email you a tracking link. You can also follow every step from your order page or with Track an order.'),
    ('returns', 'Returns', '## Our promise
You can return unworn items in their original condition within 30 days of delivery.

## Final sale
Gift cards are final sale.

## Refunds
Refunds go back to the original payment method once we have received and checked the items.'),
    ('privacy', 'Privacy', '## What we collect
We collect the details you give us to create an account and fulfil orders: your name, email address, delivery address and order history. Card details are handled by our payment provider and never reach our servers.

## How we use it
We use your details to process orders, send order and account emails, and keep your account secure.

## Your choices
Contact us to ask about the information we hold about you.'),
    ('terms', 'Terms of sale', '## Prices
Prices are in Canadian dollars. Taxes are calculated at checkout from the delivery address, or the store address for pickup.

## Orders
An order is confirmed once payment is received. We may cancel an order if an item turns out to be unavailable; any payment is then refunded in full.

## Promotions
One promo code can be used per order. Offers cannot be exchanged for cash.');

-- More store settings, edited on the admin Settings screen (Phase 10a).
INSERT INTO setting (setting_key, value, description, is_public) VALUES
    ('store.phone',          '', 'Customer service phone number; empty hides it', TRUE),
    ('store.address',        '', 'Business address shown in the footer and on invoices; empty hides it', TRUE),
    ('returns.window-days',  '30', 'Days after delivery within which unworn items can be returned', TRUE),
    ('social.instagram',     '', 'Instagram page address (https); empty hides the link', TRUE),
    ('social.tiktok',        '', 'TikTok page address (https); empty hides the link', TRUE),
    ('social.youtube',       '', 'YouTube channel address (https); empty hides the link', TRUE),
    ('social.facebook',      '', 'Facebook page address (https); empty hides the link', TRUE),
    ('social.x',             '', 'X (Twitter) page address (https); empty hides the link', TRUE)
ON CONFLICT (setting_key) DO NOTHING;
