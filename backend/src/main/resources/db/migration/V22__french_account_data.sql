-- Phase 16a: French (D110, D112) and account deletion (D113).

-- ---------------------------------------------------------------------------------------------
-- The person's language. Emails follow what is saved here, not the request that triggers them.
-- ---------------------------------------------------------------------------------------------
ALTER TABLE app_user ADD COLUMN locale VARCHAR(2) NOT NULL DEFAULT 'en' CHECK (locale IN ('en', 'fr'));
UPDATE app_user u SET locale = p.preferred_language FROM customer_profile p WHERE p.user_id = u.id;
-- Replaced by app_user.locale: one place for the language, for customers and staff alike.
ALTER TABLE customer_profile DROP COLUMN preferred_language;

ALTER TABLE customer_order     ADD COLUMN locale VARCHAR(2) NOT NULL DEFAULT 'en' CHECK (locale IN ('en', 'fr'));
ALTER TABLE gift_card_purchase ADD COLUMN locale VARCHAR(2) NOT NULL DEFAULT 'en' CHECK (locale IN ('en', 'fr'));
ALTER TABLE support_ticket     ADD COLUMN locale VARCHAR(2) NOT NULL DEFAULT 'en' CHECK (locale IN ('en', 'fr'));
ALTER TABLE subscriber         ADD COLUMN locale VARCHAR(2) NOT NULL DEFAULT 'en' CHECK (locale IN ('en', 'fr'));

-- ---------------------------------------------------------------------------------------------
-- Optional French next to the English the admin writes (D112). Empty French falls back to English.
-- Brand and product names are never translated.
-- ---------------------------------------------------------------------------------------------
ALTER TABLE content_section
    ADD COLUMN eyebrow_fr       VARCHAR(80),
    ADD COLUMN headline_fr      VARCHAR(120),
    ADD COLUMN vertical_text_fr VARCHAR(80),
    ADD COLUMN panel_title_fr   VARCHAR(60),
    ADD COLUMN body_fr          VARCHAR(400),
    ADD COLUMN cta_label_fr     VARCHAR(40);

ALTER TABLE faq_entry
    ADD COLUMN question_fr VARCHAR(200),
    ADD COLUMN answer_fr   VARCHAR(4000);

ALTER TABLE footer_link ADD COLUMN label_fr VARCHAR(40);

ALTER TABLE content_page
    ADD COLUMN title_fr VARCHAR(80),
    ADD COLUMN body_fr  VARCHAR(20000);

ALTER TABLE category
    ADD COLUMN name_fr        VARCHAR(120),
    ADD COLUMN description_fr VARCHAR(1000);

ALTER TABLE product
    ADD COLUMN description_fr     TEXT,
    ADD COLUMN fit_note_fr        VARCHAR(300),
    ADD COLUMN seo_title_fr       VARCHAR(70),
    ADD COLUMN seo_description_fr VARCHAR(160);

INSERT INTO setting (setting_key, value, description, is_public) VALUES
    ('store.announcement.fr', '', 'French text of the announcement bar; empty shows the English text', TRUE);

-- ---------------------------------------------------------------------------------------------
-- Account deletion (D113). The app_user row stays as an empty placeholder so orders, refunds, draws and the
-- audit log keep their links; everything that identifies the person is removed or replaced.
-- ---------------------------------------------------------------------------------------------
ALTER TABLE app_user DROP CONSTRAINT app_user_status;
ALTER TABLE app_user ADD CONSTRAINT app_user_status
    CHECK (status IN ('ACTIVE', 'INVITED', 'SUSPENDED', 'DISABLED', 'DELETED'));
ALTER TABLE app_user ADD COLUMN deleted_at TIMESTAMPTZ;
ALTER TABLE app_user ADD CONSTRAINT app_user_deleted CHECK ((status = 'DELETED') = (deleted_at IS NOT NULL));

-- Consent history outlives the subscriber row: the address becomes a hash and the link is cut.
ALTER TABLE consent_event ALTER COLUMN subscriber_id DROP NOT NULL;
ALTER TABLE consent_event DROP CONSTRAINT consent_event_subscriber_id_fkey;
ALTER TABLE consent_event ADD CONSTRAINT consent_event_subscriber_id_fkey
    FOREIGN KEY (subscriber_id) REFERENCES subscriber (id) ON DELETE SET NULL;

-- Still append-only, with the two changes forgetting a person needs (D113): the link to the subscriber may be cut
-- (the foreign key above, also when a campaign goes) and the address may be replaced by its hash. Nothing else.
CREATE OR REPLACE FUNCTION consent_event_append_only() RETURNS trigger LANGUAGE plpgsql AS $fn$
BEGIN
    IF (to_jsonb(NEW) - 'subscriber_id' - 'campaign_id' - 'email') = (to_jsonb(OLD) - 'subscriber_id' - 'campaign_id' - 'email')
       AND (NEW.subscriber_id IS NULL OR NEW.subscriber_id = OLD.subscriber_id)
       AND (NEW.campaign_id IS NULL OR NEW.campaign_id = OLD.campaign_id)
       AND (NEW.email = OLD.email
            OR (length(NEW.email) = 71 AND left(NEW.email, 7) = 'sha256:' AND substr(NEW.email, 8) !~ '[^0-9a-f]')) THEN
        RETURN NEW;
    END IF;
    RAISE EXCEPTION 'consent_event is append-only';
END $fn$;

-- Reviews stay, shown as "Former customer" (the storefront words it in the page's language).
ALTER TABLE product_review ADD COLUMN author_deleted BOOLEAN NOT NULL DEFAULT FALSE;
