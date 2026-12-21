-- Phase 15: marketing consent, email campaigns, click results and the price-drop digest (D101–D107).

-- ---------------------------------------------------------------------------------------------
-- Subscribers and consent (D101, D102)
-- ---------------------------------------------------------------------------------------------
-- One row per address or account. confirmed_at: when the address was first confirmed through the emailed link.
CREATE TABLE subscriber (
    id                  BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    -- The address signed up (for an account: its address at the time; email goes to the account's current one).
    email               VARCHAR(254) NOT NULL CHECK (email = lower(email)),
    user_id             BIGINT       UNIQUE REFERENCES app_user (id) ON DELETE CASCADE,
    -- Random key in unsubscribe links. Stored as is: every email rebuilds it, and it only unsubscribes.
    unsubscribe_key     VARCHAR(43)  NOT NULL UNIQUE,
    confirm_token_hash  CHAR(64)     UNIQUE,
    confirm_expires_at  TIMESTAMPTZ,
    confirmed_at        TIMESTAMPTZ,
    -- Day (store time zone) of the last price-drop digest (D106).
    last_digest_on      DATE,
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- What each subscriber wants now. A row is removed when they leave the topic. confirmed_at is set at once when a
-- signed-in customer opts in, and by the emailed link for footer and guest sign-ups. Email goes only to confirmed
-- topics, and for an account only once its email is verified.
-- One row per address among sign-ups without an account.
CREATE UNIQUE INDEX subscriber_guest_email ON subscriber (email) WHERE user_id IS NULL;

CREATE TABLE subscriber_topic (
    subscriber_id  BIGINT      NOT NULL REFERENCES subscriber (id) ON DELETE CASCADE,
    topic          VARCHAR(12) NOT NULL CHECK (topic IN ('NEWS', 'RELEASES', 'PRICE_DROPS')),
    source         VARCHAR(12) NOT NULL CHECK (source IN ('FOOTER', 'ACCOUNT', 'REGISTRATION', 'CHECKOUT', 'ADMIN')),
    subscribed_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    confirmed_at   TIMESTAMPTZ,
    PRIMARY KEY (subscriber_id, topic)
);
CREATE INDEX subscriber_topic_topic_idx ON subscriber_topic (topic);

-- Proof of consent: every grant, confirmation and withdrawal. Append-only.
CREATE TABLE consent_event (
    id             BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    subscriber_id  BIGINT       NOT NULL REFERENCES subscriber (id) ON DELETE CASCADE,
    email          VARCHAR(254) NOT NULL,
    topic          VARCHAR(12)  CHECK (topic IN ('NEWS', 'RELEASES', 'PRICE_DROPS')),
    action         VARCHAR(10)  NOT NULL CHECK (action IN ('GRANTED', 'CONFIRMED', 'WITHDRAWN')),
    source         VARCHAR(12)  NOT NULL CHECK (source IN ('FOOTER', 'ACCOUNT', 'REGISTRATION', 'CHECKOUT', 'EMAIL_LINK', 'ADMIN')),
    -- The campaign whose link was used to leave (D105 counts these).
    campaign_id    BIGINT,
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT consent_event_topic CHECK ((action = 'CONFIRMED') = (topic IS NULL))
);
CREATE INDEX consent_event_subscriber_idx ON consent_event (subscriber_id, created_at DESC);
CREATE INDEX consent_event_campaign_idx ON consent_event (campaign_id) WHERE campaign_id IS NOT NULL;

CREATE FUNCTION consent_event_append_only() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'consent_event is append-only';
END $$;
CREATE TRIGGER consent_event_no_update BEFORE UPDATE ON consent_event
    FOR EACH ROW EXECUTE FUNCTION consent_event_append_only();

-- ---------------------------------------------------------------------------------------------
-- Campaigns (D103–D107)
-- ---------------------------------------------------------------------------------------------
CREATE TABLE campaign (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    name            VARCHAR(120) NOT NULL,
    topic           VARCHAR(12)  NOT NULL CHECK (topic IN ('NEWS', 'RELEASES')),
    subject         VARCHAR(150) NOT NULL,
    preheader       VARCHAR(150),
    -- Ordered content blocks (D104), checked by the application.
    blocks          JSONB        NOT NULL DEFAULT '[]',
    -- Audience filters (D103), checked by the application.
    audience        JSONB        NOT NULL DEFAULT '{}',
    status          VARCHAR(10)  NOT NULL DEFAULT 'DRAFT'
                    CHECK (status IN ('DRAFT', 'SCHEDULED', 'SENDING', 'PAUSED', 'SENT', 'CANCELLED')),
    scheduled_at    TIMESTAMPTZ,
    started_at      TIMESTAMPTZ,
    finished_at     TIMESTAMPTZ,
    created_by      BIGINT       REFERENCES app_user (id) ON DELETE SET NULL,
    updated_by      BIGINT       REFERENCES app_user (id) ON DELETE SET NULL,
    version         BIGINT       NOT NULL DEFAULT 0,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT campaign_scheduled CHECK (status <> 'SCHEDULED' OR scheduled_at IS NOT NULL)
);
CREATE INDEX campaign_status_idx ON campaign (status, scheduled_at);

ALTER TABLE consent_event
    ADD CONSTRAINT consent_event_campaign_fk FOREIGN KEY (campaign_id) REFERENCES campaign (id) ON DELETE SET NULL;

-- The links of a campaign, saved when sending starts. Clicks redirect only to these.
CREATE TABLE campaign_link (
    id           BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    campaign_id  BIGINT        NOT NULL REFERENCES campaign (id) ON DELETE CASCADE,
    path         VARCHAR(500)  NOT NULL CHECK (path LIKE '/%' AND path NOT LIKE '//%'),
    clicks       INT           NOT NULL DEFAULT 0 CHECK (clicks >= 0),
    CONSTRAINT campaign_link_unique UNIQUE (campaign_id, path)
);

-- The audience, fixed when sending starts: one row per subscriber.
CREATE TABLE campaign_recipient (
    id                 BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    campaign_id        BIGINT       NOT NULL REFERENCES campaign (id) ON DELETE CASCADE,
    subscriber_id      BIGINT       REFERENCES subscriber (id) ON DELETE SET NULL,
    -- Random key in this person's links and unsubscribe link (D102, D105).
    recipient_key      VARCHAR(43)  NOT NULL UNIQUE,
    status             VARCHAR(8)   NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'QUEUED', 'SKIPPED')),
    outbox_message_id  BIGINT       REFERENCES outbox_message (id) ON DELETE SET NULL,
    queued_at          TIMESTAMPTZ,
    first_click_at     TIMESTAMPTZ,
    clicks             INT          NOT NULL DEFAULT 0 CHECK (clicks >= 0),
    CONSTRAINT campaign_recipient_once UNIQUE (campaign_id, subscriber_id)
);
CREATE INDEX campaign_recipient_pending_idx ON campaign_recipient (campaign_id, id) WHERE status = 'PENDING';
CREATE INDEX campaign_recipient_subscriber_idx ON campaign_recipient (subscriber_id);
CREATE INDEX campaign_recipient_outbox_idx ON campaign_recipient (outbox_message_id);

-- ---------------------------------------------------------------------------------------------
-- Outbox: marketing email waits behind service email; one-click unsubscribe header (D102, D107)
-- ---------------------------------------------------------------------------------------------
ALTER TABLE outbox_message
    ADD COLUMN priority          SMALLINT     NOT NULL DEFAULT 0,
    ADD COLUMN list_unsubscribe  VARCHAR(500);
DROP INDEX IF EXISTS outbox_message_due_idx;
CREATE INDEX outbox_message_due_priority_idx ON outbox_message (priority, next_attempt_at) WHERE status = 'PENDING';

-- ---------------------------------------------------------------------------------------------
-- Price-drop digest (D106): the price a wishlist item was saved at, or last told about.
-- ---------------------------------------------------------------------------------------------
-- The price in force now for a colour (the same rule as colourway_listing).
CREATE FUNCTION colourway_price_now(cw BIGINT) RETURNS NUMERIC(12,2) LANGUAGE sql STABLE AS $$
    SELECT COALESCE(CASE WHEN c.sale_price IS NOT NULL
                          AND (c.sale_starts_at IS NULL OR c.sale_starts_at <= now())
                          AND (c.sale_ends_at IS NULL OR c.sale_ends_at > now())
                     THEN c.sale_price END, c.regular_price)
    FROM colourway c WHERE c.id = cw
$$;

ALTER TABLE wishlist_item ADD COLUMN seen_price NUMERIC(12,2) CHECK (seen_price > 0);
UPDATE wishlist_item SET seen_price = colourway_price_now(colourway_id);

-- ---------------------------------------------------------------------------------------------
-- Permission (D107)
-- ---------------------------------------------------------------------------------------------
INSERT INTO permission (code, description) VALUES
    ('campaign.manage', 'Write, schedule and send email campaigns; see subscribers');
INSERT INTO role_permission (role_code, permission_code) VALUES ('ADMIN', 'campaign.manage');
