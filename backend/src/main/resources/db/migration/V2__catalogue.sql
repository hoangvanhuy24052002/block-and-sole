-- Phase 2: catalogue, product images, size chart, stock read model, search statistics, homepage content.

-- ---------------------------------------------------------------------------------------------
-- Brands and categories (managed in admin from Phase 7)
-- ---------------------------------------------------------------------------------------------
CREATE TABLE brand (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    slug        VARCHAR(80)   NOT NULL UNIQUE CHECK (slug ~ '^[a-z0-9]+(-[a-z0-9]+)*$'),
    name        VARCHAR(120)  NOT NULL UNIQUE,
    description VARCHAR(1000),
    logo_url    VARCHAR(1000),
    featured    BOOLEAN       NOT NULL DEFAULT FALSE,
    active      BOOLEAN       NOT NULL DEFAULT TRUE,
    version     BIGINT        NOT NULL DEFAULT 0,
    created_at  TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ   NOT NULL DEFAULT now()
);

CREATE TABLE category (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    parent_id   BIGINT        REFERENCES category (id) ON DELETE RESTRICT,
    slug        VARCHAR(80)   NOT NULL CHECK (slug ~ '^[a-z0-9]+(-[a-z0-9]+)*$'),
    path        VARCHAR(300)  NOT NULL UNIQUE CHECK (path ~ '^[a-z0-9-]+(/[a-z0-9-]+)*$'),
    name        VARCHAR(120)  NOT NULL,
    description VARCHAR(1000),
    position    INT           NOT NULL DEFAULT 0,
    featured    BOOLEAN       NOT NULL DEFAULT FALSE,
    active      BOOLEAN       NOT NULL DEFAULT TRUE,
    version     BIGINT        NOT NULL DEFAULT 0,
    created_at  TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT category_slug_unique_per_parent UNIQUE NULLS NOT DISTINCT (parent_id, slug)
);
CREATE INDEX category_parent_idx ON category (parent_id);

-- ---------------------------------------------------------------------------------------------
-- Products. Stock is never stored here; "out of stock" is derived from inventory.
-- ---------------------------------------------------------------------------------------------
CREATE TABLE product (
    id               BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    slug             VARCHAR(160)  NOT NULL UNIQUE CHECK (slug ~ '^[a-z0-9]+(-[a-z0-9]+)*$'),
    name             VARCHAR(160)  NOT NULL,
    brand_id         BIGINT        NOT NULL REFERENCES brand (id) ON DELETE RESTRICT,
    gender           VARCHAR(10)   NOT NULL CHECK (gender IN ('MEN', 'WOMEN', 'UNISEX', 'KIDS')),
    age_group        VARCHAR(20)   CHECK (age_group IN ('BIG_KIDS', 'LITTLE_KIDS', 'INFANT_TODDLER')),
    description      TEXT          NOT NULL DEFAULT '',
    upper_material   VARCHAR(120),
    material         VARCHAR(40),
    sole_material    VARCHAR(120),
    closure          VARCHAR(80),
    cushioning       VARCHAR(120),
    activity         VARCHAR(60),
    waterproof       BOOLEAN       NOT NULL DEFAULT FALSE,
    fit_note         VARCHAR(300),
    tags             TEXT[]        NOT NULL DEFAULT '{}',
    release_at       TIMESTAMPTZ,
    tax_category     VARCHAR(30)   NOT NULL CHECK (tax_category IN
                         ('FOOTWEAR_ADULT', 'FOOTWEAR_CHILD', 'APPAREL_ADULT', 'APPAREL_CHILD', 'ACCESSORY', 'GIFT_CARD')),
    status           VARCHAR(20)   NOT NULL DEFAULT 'DRAFT' CHECK (status IN
                         ('DRAFT', 'COMING_SOON', 'ACTIVE', 'DISCONTINUED', 'ARCHIVED')),
    featured         BOOLEAN       NOT NULL DEFAULT FALSE,
    published_at     TIMESTAMPTZ,
    seo_title        VARCHAR(70),
    seo_description  VARCHAR(160),
    -- Maintained by the catalogue service: name, brand, categories, colours, codes, tags, description.
    search_text      TEXT          NOT NULL DEFAULT '',
    search_vector    TSVECTOR      GENERATED ALWAYS AS (to_tsvector('english', search_text)) STORED,
    version          BIGINT        NOT NULL DEFAULT 0,
    created_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT product_kids_have_age_group CHECK ((gender = 'KIDS') = (age_group IS NOT NULL)),
    CONSTRAINT product_published_has_date CHECK (status NOT IN ('ACTIVE', 'COMING_SOON') OR published_at IS NOT NULL)
);
CREATE INDEX product_brand_idx ON product (brand_id);
CREATE INDEX product_status_idx ON product (status);
CREATE INDEX product_search_vector_idx ON product USING GIN (search_vector);
CREATE INDEX product_search_trgm_idx ON product USING GIN (search_text gin_trgm_ops);
CREATE INDEX product_name_trgm_idx ON product USING GIN (name gin_trgm_ops);

CREATE TABLE product_category (
    product_id  BIGINT NOT NULL REFERENCES product (id) ON DELETE CASCADE,
    category_id BIGINT NOT NULL REFERENCES category (id) ON DELETE RESTRICT,
    PRIMARY KEY (product_id, category_id)
);
CREATE INDEX product_category_category_idx ON product_category (category_id);

CREATE TABLE colourway (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    product_id      BIGINT        NOT NULL REFERENCES product (id) ON DELETE CASCADE,
    style_code      VARCHAR(40)   NOT NULL UNIQUE,
    name            VARCHAR(120)  NOT NULL,
    filter_colour   VARCHAR(20)   NOT NULL CHECK (filter_colour IN
                        ('black', 'white', 'grey', 'beige', 'brown', 'red', 'orange', 'yellow',
                         'green', 'blue', 'navy', 'purple', 'pink', 'multi')),
    currency        CHAR(3)       NOT NULL DEFAULT 'CAD',
    regular_price   NUMERIC(12,2) NOT NULL CHECK (regular_price > 0),
    sale_price      NUMERIC(12,2) CHECK (sale_price > 0),
    sale_starts_at  TIMESTAMPTZ,
    sale_ends_at    TIMESTAMPTZ,
    cost_price      NUMERIC(12,2) CHECK (cost_price >= 0),
    position        INT           NOT NULL DEFAULT 0,
    active          BOOLEAN       NOT NULL DEFAULT TRUE,
    version         BIGINT        NOT NULL DEFAULT 0,
    created_at      TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT colourway_sale_below_regular CHECK (sale_price IS NULL OR sale_price < regular_price),
    CONSTRAINT colourway_sale_window CHECK (sale_starts_at IS NULL OR sale_ends_at IS NULL OR sale_ends_at > sale_starts_at)
);
CREATE INDEX colourway_product_idx ON colourway (product_id);
CREATE INDEX colourway_filter_colour_idx ON colourway (filter_colour);

CREATE TABLE size_chart (
    size_system VARCHAR(20)  NOT NULL,
    label       VARCHAR(20)  NOT NULL,
    sort_order  INT          NOT NULL,
    us_men      NUMERIC(4,1),
    us_women    NUMERIC(4,1),
    uk          VARCHAR(8),
    eu          NUMERIC(4,1),
    cm          NUMERIC(4,1),
    PRIMARY KEY (size_system, label)
);

CREATE TABLE product_variant (
    id            BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    colourway_id  BIGINT       NOT NULL REFERENCES colourway (id) ON DELETE CASCADE,
    sku           VARCHAR(60)  NOT NULL UNIQUE,
    size_label    VARCHAR(20)  NOT NULL,
    size_system   VARCHAR(20)  NOT NULL CHECK (size_system IN
                      ('US_M', 'US_W', 'US_Y', 'US_C', 'EU', 'UK', 'CM', 'CLOTHING', 'CLOTHING_YOUTH', 'SOCK', 'ONE_SIZE')),
    size_sort     INT          NOT NULL,
    width         VARCHAR(20)  NOT NULL DEFAULT 'STANDARD' CHECK (width IN ('NARROW', 'STANDARD', 'WIDE', 'EXTRA_WIDE')),
    barcode       VARCHAR(32)  UNIQUE,
    weight_grams  INT          CHECK (weight_grams > 0),
    active        BOOLEAN      NOT NULL DEFAULT TRUE,
    version       BIGINT       NOT NULL DEFAULT 0,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT variant_size_unique UNIQUE (colourway_id, size_system, size_label, width)
);
CREATE INDEX product_variant_colourway_idx ON product_variant (colourway_id);
CREATE INDEX product_variant_size_idx ON product_variant (size_system, size_label);

-- ---------------------------------------------------------------------------------------------
-- Product images: one gallery per colourway. Files live in storage; PostgreSQL keeps the details.
-- ---------------------------------------------------------------------------------------------
CREATE TABLE product_image (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    colourway_id      BIGINT        NOT NULL REFERENCES colourway (id) ON DELETE CASCADE,
    storage_provider  VARCHAR(20)   NOT NULL CHECK (storage_provider IN ('LOCAL', 'CLOUDINARY')),
    storage_key       VARCHAR(300)  NOT NULL,
    url               VARCHAR(1000) NOT NULL,
    image_type        VARCHAR(20)   NOT NULL CHECK (image_type IN ('MAIN', 'FRONT', 'SIDE', 'BACK', 'TOP', 'LIFESTYLE', 'GALLERY')),
    alt_text          VARCHAR(300),
    position          INT           NOT NULL DEFAULT 0,
    is_primary        BOOLEAN       NOT NULL DEFAULT FALSE,
    width             INT           CHECK (width > 0),
    height            INT           CHECK (height > 0),
    file_size         BIGINT        CHECK (file_size > 0),
    format            VARCHAR(10)   CHECK (format IN ('jpeg', 'png', 'webp')),
    content_hash      CHAR(64),
    -- Hash of the file exactly as uploaded, before metadata removal: spots repeat uploads of the same file.
    upload_hash       CHAR(64),
    source            VARCHAR(300),
    licence           VARCHAR(300),
    credit            VARCHAR(300),
    illustrative      BOOLEAN       NOT NULL DEFAULT FALSE,
    status            VARCHAR(20)   NOT NULL DEFAULT 'PROCESSING' CHECK (status IN ('PROCESSING', 'READY', 'FAILED')),
    failure_reason    VARCHAR(500),
    created_by        VARCHAR(120)  NOT NULL,
    deleted_at        TIMESTAMPTZ,
    version           BIGINT        NOT NULL DEFAULT 0,
    created_at        TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT product_image_ready_has_details CHECK
        (status <> 'READY' OR (width IS NOT NULL AND height IS NOT NULL AND format IS NOT NULL AND file_size IS NOT NULL)),
    CONSTRAINT product_image_storage_unique UNIQUE (storage_provider, storage_key)
);
-- Only one live primary image per colourway, even under concurrent requests.
CREATE UNIQUE INDEX product_image_one_primary_idx ON product_image (colourway_id) WHERE is_primary AND deleted_at IS NULL;
CREATE INDEX product_image_colourway_idx ON product_image (colourway_id, position);

-- ---------------------------------------------------------------------------------------------
-- Stock read model. Phase 4 adds reservations, movements and transfers on top of these tables.
-- ---------------------------------------------------------------------------------------------
CREATE TABLE location (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    code        VARCHAR(20)  NOT NULL UNIQUE,
    name        VARCHAR(120) NOT NULL,
    type        VARCHAR(20)  NOT NULL CHECK (type IN ('WAREHOUSE', 'STORE')),
    ships_online BOOLEAN     NOT NULL DEFAULT FALSE,
    city        VARCHAR(80),
    province    CHAR(2),
    active      BOOLEAN      NOT NULL DEFAULT TRUE,
    version     BIGINT       NOT NULL DEFAULT 0,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE TABLE inventory (
    variant_id  BIGINT      NOT NULL REFERENCES product_variant (id) ON DELETE RESTRICT,
    location_id BIGINT      NOT NULL REFERENCES location (id) ON DELETE RESTRICT,
    on_hand     INT         NOT NULL DEFAULT 0 CHECK (on_hand >= 0),
    reserved    INT         NOT NULL DEFAULT 0 CHECK (reserved >= 0),
    version     BIGINT      NOT NULL DEFAULT 0,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (variant_id, location_id),
    CONSTRAINT inventory_reserved_within_on_hand CHECK (reserved <= on_hand)
);
CREATE INDEX inventory_location_idx ON inventory (location_id);

-- Units customers can buy online right now, per variant.
CREATE VIEW variant_online_availability AS
SELECT i.variant_id, SUM(i.on_hand - i.reserved)::INT AS available
FROM inventory i
JOIN location l ON l.id = i.location_id AND l.active AND l.ships_online
GROUP BY i.variant_id;

-- What the storefront lists: active colours that have a ready primary image, with the price in force now,
-- the calculated discount (never stored) and units available online.
CREATE VIEW colourway_listing AS
SELECT c.id, c.product_id, c.style_code, c.name, c.filter_colour, c.position, c.currency, c.regular_price,
       s.active_sale AS sale_price,
       COALESCE(s.active_sale, c.regular_price) AS price,
       CASE WHEN s.active_sale IS NULL THEN 0
            ELSE floor((c.regular_price - s.active_sale) * 100 / c.regular_price)::INT END AS discount_percent,
       COALESCE((SELECT SUM(GREATEST(a.available, 0)) FROM product_variant v
                 JOIN variant_online_availability a ON a.variant_id = v.id
                 WHERE v.colourway_id = c.id AND v.active), 0)::INT AS available,
       pi.id AS primary_image_id
FROM colourway c
CROSS JOIN LATERAL (
    SELECT CASE WHEN c.sale_price IS NOT NULL
                 AND (c.sale_starts_at IS NULL OR c.sale_starts_at <= now())
                 AND (c.sale_ends_at IS NULL OR c.sale_ends_at > now())
           THEN c.sale_price END AS active_sale) s
JOIN product_image pi ON pi.colourway_id = c.id AND pi.is_primary AND pi.deleted_at IS NULL AND pi.status = 'READY'
WHERE c.active;

-- ---------------------------------------------------------------------------------------------
-- Search statistics (popular searches). No personal data: only the normalised query text.
-- ---------------------------------------------------------------------------------------------
CREATE TABLE search_query_stat (
    query             VARCHAR(100) PRIMARY KEY,
    search_count      BIGINT       NOT NULL DEFAULT 0,
    last_result_count INT          NOT NULL DEFAULT 0,
    last_searched_at  TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX search_query_stat_popular_idx ON search_query_stat (search_count DESC) WHERE last_result_count > 0;

-- ---------------------------------------------------------------------------------------------
-- Homepage content (edited in admin from Phase 10) and the photos it uses.
-- ---------------------------------------------------------------------------------------------
CREATE TABLE media_asset (
    id               BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    storage_provider VARCHAR(20)   NOT NULL CHECK (storage_provider IN ('LOCAL', 'CLOUDINARY')),
    storage_key      VARCHAR(300)  NOT NULL,
    url              VARCHAR(1000) NOT NULL,
    alt_text         VARCHAR(300)  NOT NULL,
    width            INT           NOT NULL CHECK (width > 0),
    height           INT           NOT NULL CHECK (height > 0),
    file_size        BIGINT        NOT NULL CHECK (file_size > 0),
    format           VARCHAR(10)   NOT NULL CHECK (format IN ('jpeg', 'png', 'webp')),
    content_hash     CHAR(64)      NOT NULL,
    source           VARCHAR(300)  NOT NULL,
    licence          VARCHAR(300)  NOT NULL,
    credit           VARCHAR(300),
    credit_url       VARCHAR(500),
    created_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT media_asset_storage_unique UNIQUE (storage_provider, storage_key)
);

CREATE TABLE content_section (
    id                  BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    section_key         VARCHAR(60)  NOT NULL UNIQUE,
    section_type        VARCHAR(30)  NOT NULL CHECK (section_type IN ('HERO', 'EDITORIAL')),
    position            INT          NOT NULL DEFAULT 0,
    visible             BOOLEAN      NOT NULL DEFAULT TRUE,
    starts_at           TIMESTAMPTZ,
    ends_at             TIMESTAMPTZ,
    eyebrow             VARCHAR(80),
    headline            VARCHAR(120) NOT NULL,
    vertical_text       VARCHAR(80),
    panel_title         VARCHAR(60),
    body                VARCHAR(400),
    cta_label           VARCHAR(40),
    cta_href            VARCHAR(300) CHECK (cta_href IS NULL OR cta_href ~ '^/[A-Za-z0-9/_?=&.-]*$'),
    primary_asset_id    BIGINT       REFERENCES media_asset (id) ON DELETE RESTRICT,
    secondary_asset_id  BIGINT       REFERENCES media_asset (id) ON DELETE RESTRICT,
    version             BIGINT       NOT NULL DEFAULT 0,
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT content_section_window CHECK (starts_at IS NULL OR ends_at IS NULL OR ends_at > starts_at),
    CONSTRAINT content_section_cta_pair CHECK ((cta_label IS NULL) = (cta_href IS NULL))
);
CREATE INDEX content_section_primary_asset_idx ON content_section (primary_asset_id);
CREATE INDEX content_section_secondary_asset_idx ON content_section (secondary_asset_id);

INSERT INTO setting (setting_key, value, description, is_public) VALUES
    ('store.delivery-note', 'Free standard shipping on orders of $99 or more. Free returns within 30 days.',
     'Short delivery and returns note shown on product pages', TRUE);
