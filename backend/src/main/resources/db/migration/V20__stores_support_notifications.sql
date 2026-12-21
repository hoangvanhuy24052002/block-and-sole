-- Phase 14: store locator, support tickets, in-app notifications and notification preferences (D92–D100).

-- ---------------------------------------------------------------------------------------------
-- Store details on the existing locations (D93). Only stores marked "listed" appear in the store locator.
-- ---------------------------------------------------------------------------------------------
ALTER TABLE location
    ADD COLUMN slug          VARCHAR(80)  UNIQUE CHECK (slug ~ '^[a-z0-9]+(-[a-z0-9]+)*$'),
    ADD COLUMN address_line1 VARCHAR(120),
    ADD COLUMN address_line2 VARCHAR(120),
    ADD COLUMN postal_code   VARCHAR(7)   CHECK (postal_code ~ '^[A-Z][0-9][A-Z] [0-9][A-Z][0-9]$'),
    ADD COLUMN phone         VARCHAR(20),
    ADD COLUMN description   VARCHAR(500),
    ADD COLUMN time_zone     VARCHAR(40)  NOT NULL DEFAULT 'America/Toronto',
    ADD COLUMN offers_pickup BOOLEAN      NOT NULL DEFAULT TRUE,
    ADD COLUMN listed        BOOLEAN      NOT NULL DEFAULT FALSE;
ALTER TABLE location ADD CONSTRAINT location_listed_store CHECK (
    NOT listed OR (type = 'STORE' AND slug IS NOT NULL AND address_line1 IS NOT NULL AND city IS NOT NULL
                   AND province IS NOT NULL AND postal_code IS NOT NULL));

-- Weekly hours: one row per day (ISO 1 = Monday … 7 = Sunday). A missing day means closed.
CREATE TABLE store_hours (
    location_id BIGINT   NOT NULL REFERENCES location (id) ON DELETE CASCADE,
    day_of_week SMALLINT NOT NULL CHECK (day_of_week BETWEEN 1 AND 7),
    opens_at    TIME     NOT NULL,
    closes_at   TIME     NOT NULL,
    PRIMARY KEY (location_id, day_of_week),
    CONSTRAINT store_hours_order CHECK (opens_at < closes_at)
);

-- Holiday hours win over the weekly hours on their date (D93). No times means closed that day.
CREATE TABLE store_holiday_hours (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    location_id BIGINT       NOT NULL REFERENCES location (id) ON DELETE CASCADE,
    on_date     DATE         NOT NULL,
    opens_at    TIME,
    closes_at   TIME,
    note        VARCHAR(80)  NOT NULL CHECK (length(btrim(note)) > 0),
    UNIQUE (location_id, on_date),
    CONSTRAINT store_holiday_times CHECK ((opens_at IS NULL) = (closes_at IS NULL) AND (opens_at IS NULL OR opens_at < closes_at))
);

-- Store photos, public like product images.
CREATE TABLE store_image (
    id               BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    location_id      BIGINT        NOT NULL REFERENCES location (id) ON DELETE CASCADE,
    storage_provider VARCHAR(20)   NOT NULL CHECK (storage_provider IN ('LOCAL', 'CLOUDINARY')),
    storage_key      VARCHAR(300)  NOT NULL UNIQUE,
    url              VARCHAR(1000) NOT NULL,
    width            INT           NOT NULL CHECK (width > 0),
    height           INT           NOT NULL CHECK (height > 0),
    alt_text         VARCHAR(200)  NOT NULL CHECK (length(btrim(alt_text)) > 0),
    position         INT           NOT NULL DEFAULT 0,
    created_at       TIMESTAMPTZ   NOT NULL DEFAULT now()
);
CREATE INDEX store_image_location_idx ON store_image (location_id, position);

-- ---------------------------------------------------------------------------------------------
-- Support tickets (D94–D98)
-- ---------------------------------------------------------------------------------------------
CREATE TABLE support_ticket (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    ticket_number     VARCHAR(11)  NOT NULL UNIQUE CHECK (ticket_number ~ '^SR-[0-9A-Z]{8}$'),
    user_id           BIGINT       REFERENCES app_user (id) ON DELETE SET NULL,
    -- Guests (and accounts later deleted) are reached at this address; customers at their account email.
    email             VARCHAR(254) NOT NULL,
    name              VARCHAR(120) NOT NULL CHECK (length(btrim(name)) > 0),
    -- Opened by a guest through the contact form (D94); reached by private links (support_link).
    guest             BOOLEAN      NOT NULL,
    category          VARCHAR(20)  NOT NULL CHECK (category IN
                          ('ORDER', 'PAYMENT', 'SHIPPING', 'RETURNS', 'PRODUCT', 'ACCOUNT', 'OTHER')),
    priority          VARCHAR(10)  NOT NULL CHECK (priority IN ('LOW', 'NORMAL', 'HIGH', 'URGENT')),
    status            VARCHAR(20)  NOT NULL DEFAULT 'OPEN' CHECK (status IN
                          ('OPEN', 'WAITING_ON_CUSTOMER', 'WAITING_ON_US', 'RESOLVED', 'CLOSED')),
    subject           VARCHAR(150) NOT NULL CHECK (length(btrim(subject)) > 0),
    order_number      VARCHAR(11),
    location_id       BIGINT       REFERENCES location (id) ON DELETE SET NULL,
    assigned_to       BIGINT       REFERENCES app_user (id) ON DELETE SET NULL,
    resolved_at       TIMESTAMPTZ,
    closed_at         TIMESTAMPTZ,
    last_message_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    version           BIGINT       NOT NULL DEFAULT 0,
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX support_ticket_user_idx ON support_ticket (user_id, last_message_at DESC);
CREATE INDEX support_ticket_status_idx ON support_ticket (status, last_message_at DESC);
CREATE INDEX support_ticket_location_idx ON support_ticket (location_id);
CREATE INDEX support_ticket_assigned_idx ON support_ticket (assigned_to);
CREATE INDEX support_ticket_resolved_idx ON support_ticket (resolved_at) WHERE status = 'RESOLVED';

-- Private links for guest tickets (D94): every email to a guest carries a new random token; only its SHA-256 is
-- stored. Each link opens that one ticket until it expires.
CREATE TABLE support_link (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    ticket_id   BIGINT      NOT NULL REFERENCES support_ticket (id) ON DELETE CASCADE,
    token_hash  CHAR(64)    NOT NULL UNIQUE,
    expires_at  TIMESTAMPTZ NOT NULL,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX support_link_ticket_idx ON support_link (ticket_id);

-- Messages are plain text (D69). Internal notes are written by staff and never shown to the customer.
CREATE TABLE support_message (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    ticket_id   BIGINT        NOT NULL REFERENCES support_ticket (id) ON DELETE CASCADE,
    author_type VARCHAR(10)   NOT NULL CHECK (author_type IN ('CUSTOMER', 'STAFF')),
    author_id   BIGINT        REFERENCES app_user (id) ON DELETE SET NULL,
    body        VARCHAR(5000) NOT NULL CHECK (length(btrim(body)) > 0),
    internal    BOOLEAN       NOT NULL DEFAULT FALSE,
    created_at  TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT support_message_internal_staff CHECK (NOT internal OR author_type = 'STAFF')
);
CREATE INDEX support_message_ticket_idx ON support_message (ticket_id, id);

-- Attachments live in private storage (D95), served only through the API.
CREATE TABLE support_attachment (
    id           BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    message_id   BIGINT       NOT NULL REFERENCES support_message (id) ON DELETE CASCADE,
    storage_key  VARCHAR(200) NOT NULL UNIQUE,
    media_type   VARCHAR(20)  NOT NULL CHECK (media_type IN ('image/jpeg', 'image/png', 'image/webp')),
    file_size    INT          NOT NULL CHECK (file_size > 0 AND file_size <= 5242880),
    width        INT          NOT NULL CHECK (width > 0),
    height       INT          NOT NULL CHECK (height > 0),
    content_hash CHAR(64)     NOT NULL,
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX support_attachment_message_idx ON support_attachment (message_id);

-- Ticket history, append-only like draw_event.
CREATE TABLE support_event (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    ticket_id   BIGINT       NOT NULL REFERENCES support_ticket (id) ON DELETE CASCADE,
    event       VARCHAR(20)  NOT NULL CHECK (event IN
                    ('OPENED', 'CUSTOMER_REPLY', 'STAFF_REPLY', 'NOTE', 'STATUS', 'PRIORITY', 'ASSIGNED', 'STORE', 'AUTO_CLOSED')),
    from_value  VARCHAR(80),
    to_value    VARCHAR(80),
    actor_id    BIGINT       REFERENCES app_user (id) ON DELETE SET NULL,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX support_event_ticket_idx ON support_event (ticket_id, id);

CREATE FUNCTION support_event_append_only() RETURNS trigger AS $$
BEGIN
    RAISE EXCEPTION 'support_event is append-only';
END;
$$ LANGUAGE plpgsql;
CREATE TRIGGER support_event_no_update BEFORE UPDATE ON support_event FOR EACH ROW EXECUTE FUNCTION support_event_append_only();

-- Staff who answer tickets (D97). support.manage (V4) already belongs to STAFF and ADMIN; order managers join them.
INSERT INTO role_permission (role_code, permission_code) VALUES ('ORDER_MANAGER', 'support.manage');

-- ---------------------------------------------------------------------------------------------
-- In-app notifications and preferences (D99, D100)
-- ---------------------------------------------------------------------------------------------
CREATE TABLE notification (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id     BIGINT       NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    topic       VARCHAR(10)  NOT NULL CHECK (topic IN ('ORDER', 'SUPPORT', 'RELEASE', 'DRAW')),
    title       VARCHAR(150) NOT NULL,
    body        VARCHAR(500) NOT NULL,
    -- A store path such as /account/orders/BS-7K2M9QXA, never an outside address.
    link        VARCHAR(300) CHECK (link ~ '^/[A-Za-z0-9/_?=&.%-]*$'),
    read_at     TIMESTAMPTZ,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX notification_user_idx ON notification (user_id, created_at DESC);
CREATE INDEX notification_unread_idx ON notification (user_id) WHERE read_at IS NULL;
CREATE INDEX notification_created_idx ON notification (created_at);

-- No row means the default: everything on.
CREATE TABLE notification_preference (
    user_id     BIGINT      NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    topic       VARCHAR(10) NOT NULL CHECK (topic IN ('ORDER', 'SUPPORT', 'RELEASE', 'DRAW')),
    in_app      BOOLEAN     NOT NULL DEFAULT TRUE,
    email       BOOLEAN     NOT NULL DEFAULT TRUE,
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, topic)
);

-- ---------------------------------------------------------------------------------------------
-- Help content: fill the FAQ gaps (exchanges, authenticity, support) and link the new pages.
-- ---------------------------------------------------------------------------------------------
INSERT INTO faq_entry (topic, question, answer, position) VALUES
    ('RETURNS', 'Can I exchange for another size?',
     'Yes. Start a return from your order page (or Track an order as a guest), choose Exchange and pick the new size of the same shoe. We hold the new size once we approve it and send it when your pair reaches us. There is no charge.', 1),
    ('PRODUCTS', 'Are your shoes authentic?',
     'Yes. Everything we sell comes from the brands or their authorised distributors, never from resellers. If something about your pair doesn''t look right, open a support ticket with photos and we will look into it.', 0),
    ('ORDERS', 'How do I contact customer care?',
     'Use the contact form under Help, or open a ticket from Account, then Support. We reply by email, usually within one business day. Signed-in customers can follow every ticket in their account.', 2),
    ('SHIPPING', 'Which stores offer pickup?',
     'Find a store lists every store, its hours and whether it offers pickup. You choose the store at checkout.', 3);

INSERT INTO footer_link (column_key, label, href, position)
SELECT 'HELP', 'Contact us', '/help/contact', COALESCE(MAX(position), 0) + 1 FROM footer_link WHERE column_key = 'HELP';
INSERT INTO footer_link (column_key, label, href, position)
SELECT 'HELP', 'Find a store', '/stores', COALESCE(MAX(position), 0) + 1 FROM footer_link WHERE column_key = 'HELP';
