-- Phase 1: foundation.
-- pg_trgm is enabled now so Phase 2 search migrations can rely on it.
CREATE EXTENSION IF NOT EXISTS pg_trgm;

-- Store-wide settings managed in admin (Phase 10). Secrets never go here: they stay in
-- environment variables (spec section 14).
CREATE TABLE setting (
    setting_key  VARCHAR(100) PRIMARY KEY,
    value        TEXT         NOT NULL,
    description  VARCHAR(500) NOT NULL,
    is_public    BOOLEAN      NOT NULL DEFAULT FALSE,
    version      BIGINT       NOT NULL DEFAULT 0,
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT setting_key_format CHECK (setting_key ~ '^[a-z][a-z0-9]*(\.[a-z][a-z0-9-]*)+$')
);

COMMENT ON COLUMN setting.is_public IS 'TRUE when the value may be shown to anonymous storefront visitors.';

INSERT INTO setting (setting_key, value, description, is_public) VALUES
    ('store.name',         'Block & Sole',                                   'Store name shown in titles and emails', TRUE),
    ('store.slogan',       'THE CULTURE. THE COMFORT. THE SOLE.',             'Brand slogan', TRUE),
    ('store.announcement', 'Free standard shipping on orders of $99 or more', 'Text of the storefront announcement bar; empty hides the bar', TRUE),
    ('store.support-email','support@blockandsole.ca',                         'Customer support email address', TRUE),
    ('store.country',      'CA',                                              'ISO 3166-1 country the store sells to', TRUE),
    ('store.currency',     'CAD',                                             'ISO 4217 currency for all prices', TRUE),
    ('store.time-zone',    'America/Toronto',                                 'Time zone for reports and opening hours', FALSE);
