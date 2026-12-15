-- Phase 3a: accounts, roles and permissions, email tokens, addresses, email outbox.

-- Permissions are the unit of access. Roles are bundles of permissions (spec section 5).
CREATE TABLE permission (
    code         VARCHAR(60)  PRIMARY KEY,
    description  VARCHAR(300) NOT NULL,
    CONSTRAINT permission_code_format CHECK (code ~ '^[a-z][a-z-]*\.[a-z][a-z-]*$')
);

CREATE TABLE role (
    code         VARCHAR(40)  PRIMARY KEY,
    name         VARCHAR(80)  NOT NULL,
    description  VARCHAR(300) NOT NULL,
    -- Staff roles need multi-factor sign-in before their permissions apply (Phase 3b).
    is_staff     BOOLEAN      NOT NULL,
    CONSTRAINT role_code_format CHECK (code ~ '^[A-Z][A-Z_]*$')
);

CREATE TABLE role_permission (
    role_code        VARCHAR(40) NOT NULL REFERENCES role (code) ON DELETE CASCADE,
    permission_code  VARCHAR(60) NOT NULL REFERENCES permission (code) ON DELETE RESTRICT,
    PRIMARY KEY (role_code, permission_code)
);
CREATE INDEX role_permission_permission_idx ON role_permission (permission_code);

CREATE TABLE app_user (
    id                  BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    email               VARCHAR(254) NOT NULL,
    password_hash       VARCHAR(100) NOT NULL,
    first_name          VARCHAR(60)  NOT NULL,
    last_name           VARCHAR(60)  NOT NULL,
    status              VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE',
    email_verified_at   TIMESTAMPTZ,
    failed_login_count  INTEGER      NOT NULL DEFAULT 0,
    locked_until        TIMESTAMPTZ,
    last_login_at       TIMESTAMPTZ,
    password_changed_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    version             BIGINT       NOT NULL DEFAULT 0,
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT app_user_email_lower CHECK (email = lower(email)),
    CONSTRAINT app_user_email_shape CHECK (email ~ '^[^@\s]+@[^@\s]+\.[^@\s]+$'),
    CONSTRAINT app_user_status CHECK (status IN ('ACTIVE', 'SUSPENDED', 'DISABLED')),
    CONSTRAINT app_user_failed_logins CHECK (failed_login_count >= 0)
);
CREATE UNIQUE INDEX app_user_email_key ON app_user (email);

CREATE TABLE user_role (
    user_id     BIGINT      NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    role_code   VARCHAR(40) NOT NULL REFERENCES role (code) ON DELETE RESTRICT,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, role_code)
);
CREATE INDEX user_role_role_idx ON user_role (role_code);

-- Customer details that staff accounts do not need.
CREATE TABLE customer_profile (
    user_id             BIGINT      PRIMARY KEY REFERENCES app_user (id) ON DELETE CASCADE,
    phone               VARCHAR(20),
    birth_date          DATE,
    preferred_language  VARCHAR(2)  NOT NULL DEFAULT 'en',
    version             BIGINT      NOT NULL DEFAULT 0,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT customer_profile_language CHECK (preferred_language IN ('en', 'fr')),
    CONSTRAINT customer_profile_phone CHECK (phone IS NULL OR phone ~ '^\+?[0-9 ()\-]{7,20}$')
);

-- Single-use email tokens. Only a SHA-256 hash is stored; the raw token exists only in the email.
CREATE TABLE user_token (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id     BIGINT      NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    purpose     VARCHAR(20) NOT NULL,
    token_hash  CHAR(64)    NOT NULL,
    expires_at  TIMESTAMPTZ NOT NULL,
    used_at     TIMESTAMPTZ,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT user_token_purpose CHECK (purpose IN ('VERIFY_EMAIL', 'RESET_PASSWORD')),
    CONSTRAINT user_token_hash_hex CHECK (token_hash ~ '^[0-9a-f]{64}$')
);
CREATE UNIQUE INDEX user_token_hash_key ON user_token (token_hash);
CREATE INDEX user_token_user_idx ON user_token (user_id, purpose);

CREATE TABLE user_address (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id           BIGINT      NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    first_name        VARCHAR(60) NOT NULL,
    last_name         VARCHAR(60) NOT NULL,
    company           VARCHAR(100),
    line1             VARCHAR(120) NOT NULL,
    line2             VARCHAR(120),
    city              VARCHAR(80) NOT NULL,
    province          VARCHAR(2)  NOT NULL,
    postal_code       VARCHAR(7)  NOT NULL,
    country           VARCHAR(2)  NOT NULL DEFAULT 'CA',
    phone             VARCHAR(20),
    is_default        BOOLEAN     NOT NULL DEFAULT FALSE,
    version           BIGINT      NOT NULL DEFAULT 0,
    created_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT user_address_province CHECK (province IN
        ('AB','BC','MB','NB','NL','NS','NT','NU','ON','PE','QC','SK','YT')),
    -- Stored normalised as "A1A 1A1". Canadian postal codes never use D, F, I, O, Q or U,
    -- and never start with W or Z.
    CONSTRAINT user_address_postal_code CHECK
        (postal_code ~ '^[ABCEGHJ-NPRSTVXY][0-9][ABCEGHJ-NPRSTV-Z] [0-9][ABCEGHJ-NPRSTV-Z][0-9]$'),
    CONSTRAINT user_address_country CHECK (country = 'CA'),
    CONSTRAINT user_address_phone CHECK (phone IS NULL OR phone ~ '^\+?[0-9 ()\-]{7,20}$')
);
CREATE INDEX user_address_user_idx ON user_address (user_id);
CREATE UNIQUE INDEX user_address_one_default ON user_address (user_id) WHERE is_default;

-- Transactional outbox: rows are written in the same transaction as the change that causes
-- them and delivered afterwards with retries, so email is never sent inside a transaction.
CREATE TABLE outbox_message (
    id               BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    kind             VARCHAR(20)  NOT NULL,
    recipient        VARCHAR(254) NOT NULL,
    subject          VARCHAR(200) NOT NULL,
    -- Cleared after delivery: bodies can hold single-use links.
    body_text        TEXT,
    body_html        TEXT,
    status           VARCHAR(10)  NOT NULL DEFAULT 'PENDING',
    attempts         INTEGER      NOT NULL DEFAULT 0,
    next_attempt_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    claimed_until    TIMESTAMPTZ,
    last_error       VARCHAR(500),
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    sent_at          TIMESTAMPTZ,
    CONSTRAINT outbox_message_kind CHECK (kind IN ('EMAIL')),
    CONSTRAINT outbox_message_status CHECK (status IN ('PENDING', 'SENT', 'FAILED')),
    CONSTRAINT outbox_message_attempts CHECK (attempts >= 0)
);
CREATE INDEX outbox_message_due_idx ON outbox_message (next_attempt_at) WHERE status = 'PENDING';

INSERT INTO permission (code, description) VALUES
    ('account.manage',        'Manage own profile, password and addresses'),
    ('wishlist.manage',       'Manage own wishlist'),
    ('review.write',          'Write and edit own reviews'),
    ('rewards.use',           'View and redeem own rewards'),
    ('returns.request',       'Request returns and exchanges for own orders'),
    ('support.use',           'Open and reply to own support tickets'),
    ('pickup.manage',         'Handle store pickup orders for the assigned store'),
    ('stock.view',            'Look up stock levels'),
    ('stock.manage',          'Adjust stock and receive goods'),
    ('warehouse.manage',      'Manage warehouses and store locations'),
    ('transfer.manage',       'Create and receive stock transfers'),
    ('supplier.manage',       'Manage suppliers and purchase orders'),
    ('support.manage',        'Answer and manage customer support tickets'),
    ('order.view',            'View all orders'),
    ('order.manage',          'Process, ship and cancel orders'),
    ('returns.manage',        'Approve, receive and inspect returns and exchanges'),
    ('refund.issue',          'Issue refunds'),
    ('product.manage',        'Create, edit, publish and archive products and images'),
    ('cost.view',             'See cost prices and margins'),
    ('pricing.manage',        'Change prices, promotions, coupons and gift cards'),
    ('customer.manage',       'View and manage customer accounts'),
    ('content.manage',        'Edit homepage, banners and pages'),
    ('analytics.view',        'View dashboards and sales reports'),
    ('staff.manage',          'Invite staff and assign roles'),
    ('settings.manage',       'Change store settings'),
    ('audit.view',            'Read the audit log');

INSERT INTO role (code, name, description, is_staff) VALUES
    ('CUSTOMER',          'Customer',          'Shopper with an account', FALSE),
    ('STAFF',             'Store staff',       'Pickup orders and stock lookup for the assigned store; support tickets', TRUE),
    ('INVENTORY_MANAGER', 'Inventory manager', 'Stock, warehouses, transfers, suppliers and purchase orders', TRUE),
    ('ORDER_MANAGER',     'Order manager',     'Orders, shipping, returns, exchanges and refunds', TRUE),
    ('ADMIN',             'Administrator',     'Everything, including staff, pricing, settings and the audit log', TRUE);

INSERT INTO role_permission (role_code, permission_code) VALUES
    ('CUSTOMER', 'account.manage'), ('CUSTOMER', 'wishlist.manage'), ('CUSTOMER', 'review.write'),
    ('CUSTOMER', 'rewards.use'), ('CUSTOMER', 'returns.request'), ('CUSTOMER', 'support.use'),
    ('STAFF', 'pickup.manage'), ('STAFF', 'stock.view'), ('STAFF', 'support.manage'),
    ('INVENTORY_MANAGER', 'stock.view'), ('INVENTORY_MANAGER', 'stock.manage'),
    ('INVENTORY_MANAGER', 'warehouse.manage'), ('INVENTORY_MANAGER', 'transfer.manage'),
    ('INVENTORY_MANAGER', 'supplier.manage'),
    ('ORDER_MANAGER', 'order.view'), ('ORDER_MANAGER', 'order.manage'),
    ('ORDER_MANAGER', 'returns.manage'), ('ORDER_MANAGER', 'refund.issue');

INSERT INTO role_permission (role_code, permission_code)
SELECT 'ADMIN', code FROM permission
WHERE code NOT IN ('wishlist.manage', 'review.write', 'rewards.use', 'returns.request', 'support.use');
