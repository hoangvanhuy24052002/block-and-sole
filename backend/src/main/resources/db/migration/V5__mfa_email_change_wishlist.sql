-- Phase 3b: staff multi-factor sign-in, email address change, wishlist.

-- One authenticator app per account. The TOTP secret is encrypted with AES-GCM using a key from
-- the environment (MFA_ENCRYPTION_KEY); the database alone cannot produce codes.
CREATE TABLE user_mfa (
    user_id                    BIGINT       PRIMARY KEY REFERENCES app_user (id) ON DELETE CASCADE,
    -- The confirmed authenticator. NULL until the first set-up is confirmed with a code.
    secret_ciphertext          VARCHAR(200),
    confirmed_at               TIMESTAMPTZ,
    -- A new authenticator being set up; replaces the confirmed one only once a code from it works.
    pending_secret_ciphertext  VARCHAR(200),
    pending_created_at         TIMESTAMPTZ,
    -- Last accepted 30-second time step, so a code cannot be used twice.
    last_used_step             BIGINT,
    created_at                 TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at                 TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT user_mfa_confirmed CHECK ((secret_ciphertext IS NULL) = (confirmed_at IS NULL)),
    CONSTRAINT user_mfa_pending CHECK ((pending_secret_ciphertext IS NULL) = (pending_created_at IS NULL)),
    CONSTRAINT user_mfa_not_empty CHECK (secret_ciphertext IS NOT NULL OR pending_secret_ciphertext IS NOT NULL)
);

-- Ten single-use codes for a lost phone. Only SHA-256 hashes are stored.
CREATE TABLE user_recovery_code (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id     BIGINT      NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    code_hash   CHAR(64)    NOT NULL,
    used_at     TIMESTAMPTZ,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT user_recovery_code_hash_hex CHECK (code_hash ~ '^[0-9a-f]{64}$'),
    CONSTRAINT user_recovery_code_unique UNIQUE (user_id, code_hash)
);

-- Email change: the new address is confirmed with a token sent to it.
ALTER TABLE user_token ADD COLUMN new_email VARCHAR(254);
ALTER TABLE user_token DROP CONSTRAINT user_token_purpose;
ALTER TABLE user_token ADD CONSTRAINT user_token_purpose
    CHECK (purpose IN ('VERIFY_EMAIL', 'RESET_PASSWORD', 'CHANGE_EMAIL'));
ALTER TABLE user_token ADD CONSTRAINT user_token_new_email
    CHECK ((purpose = 'CHANGE_EMAIL') = (new_email IS NOT NULL)
           AND (new_email IS NULL OR new_email = lower(new_email)));

-- One wishlist per customer, created on first save.
CREATE TABLE wishlist (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id     BIGINT      NOT NULL UNIQUE REFERENCES app_user (id) ON DELETE CASCADE,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- A saved colour, optionally with a size. Removing a colourway or size from the catalogue
-- removes it from wishlists; products in orders are archived, never deleted, so this is rare.
CREATE TABLE wishlist_item (
    id            BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    wishlist_id   BIGINT      NOT NULL REFERENCES wishlist (id) ON DELETE CASCADE,
    colourway_id  BIGINT      NOT NULL REFERENCES colourway (id) ON DELETE CASCADE,
    variant_id    BIGINT      REFERENCES product_variant (id) ON DELETE CASCADE,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT wishlist_item_unique UNIQUE NULLS NOT DISTINCT (wishlist_id, colourway_id, variant_id)
);
CREATE INDEX wishlist_item_list_idx ON wishlist_item (wishlist_id, created_at DESC);
CREATE INDEX wishlist_item_colourway_idx ON wishlist_item (colourway_id);
CREATE INDEX wishlist_item_variant_idx ON wishlist_item (variant_id) WHERE variant_id IS NOT NULL;

-- Every staff member manages their own name, password and authenticator. Like all staff-role
-- permissions, this reaches a staff-only account only after two-step sign-in.
INSERT INTO role_permission (role_code, permission_code)
SELECT r.code, 'account.manage' FROM role r
WHERE r.code IN ('STAFF', 'INVENTORY_MANAGER', 'ORDER_MANAGER')
ON CONFLICT DO NOTHING;
