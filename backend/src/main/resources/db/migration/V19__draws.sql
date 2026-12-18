-- Phase 13b: draws for high-demand releases (D87–D91).
-- A release is sold first-come (13a) or by draw. A draw release takes entries from entry_opens_at until its
-- release time, then the draw runs once (SecureRandom order per size, equal odds). Winners and waitlist offers
-- hold one pair for 24 hours and pay through the normal bag and checkout.

ALTER TABLE product_release
    ADD COLUMN method          VARCHAR(12) NOT NULL DEFAULT 'FIRST_COME',
    ADD COLUMN entry_opens_at  TIMESTAMPTZ,
    -- Set once by the draw run; a second run sees it and changes nothing.
    ADD COLUMN drawn_at        TIMESTAMPTZ,
    ADD COLUMN drawn_by        BIGINT REFERENCES app_user (id) ON DELETE SET NULL,
    -- Every hold is settled and the waitlist is closed: what is left sells first-come.
    ADD COLUMN draw_closed_at  TIMESTAMPTZ,
    ADD CONSTRAINT product_release_method CHECK (method IN ('FIRST_COME', 'DRAW')),
    ADD CONSTRAINT product_release_draw_entry CHECK (
        (method = 'DRAW' AND entry_opens_at IS NOT NULL AND entry_opens_at < release_at)
        OR (method = 'FIRST_COME' AND entry_opens_at IS NULL AND drawn_at IS NULL)),
    ADD CONSTRAINT product_release_draw_closed CHECK (draw_closed_at IS NULL OR drawn_at IS NOT NULL);

-- One entry per account and release (withdrawing keeps the row; entering again reuses it).
CREATE TABLE draw_entry (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    release_id  BIGINT      NOT NULL REFERENCES product_release (id) ON DELETE RESTRICT,
    user_id     BIGINT      NOT NULL REFERENCES app_user (id) ON DELETE RESTRICT,
    variant_id  BIGINT      NOT NULL REFERENCES product_variant (id) ON DELETE RESTRICT,
    status      VARCHAR(14) NOT NULL DEFAULT 'ENTERED',
    -- Place in the random order of this size (1 = drawn first). Winners are the first places that got a pair.
    draw_rank   INT,
    -- WON and OFFERED hold one pair (stock reservation 'DRAW-<id>') until pay_by.
    pay_by      TIMESTAMPTZ,
    order_id    BIGINT REFERENCES customer_order (id) ON DELETE SET NULL,
    version     INT         NOT NULL DEFAULT 0,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT draw_entry_once UNIQUE (release_id, user_id),
    CONSTRAINT draw_entry_status CHECK (status IN
        ('ENTERED', 'WITHDRAWN', 'WON', 'WAITLIST', 'OFFERED', 'PURCHASED', 'EXPIRED', 'NOT_SELECTED')),
    CONSTRAINT draw_entry_rank CHECK ((status IN ('ENTERED', 'WITHDRAWN')) = (draw_rank IS NULL)),
    CONSTRAINT draw_entry_hold CHECK ((status IN ('WON', 'OFFERED')) = (pay_by IS NOT NULL))
);
CREATE INDEX draw_entry_release_idx ON draw_entry (release_id, variant_id, status, draw_rank);
CREATE INDEX draw_entry_user_idx ON draw_entry (user_id);
CREATE INDEX draw_entry_hold_idx ON draw_entry (pay_by) WHERE status IN ('WON', 'OFFERED');
CREATE INDEX draw_entry_order_idx ON draw_entry (order_id) WHERE order_id IS NOT NULL;

-- The draw's audit trail: append-only, shown to staff. Staff cannot choose winners; nothing here can be edited.
CREATE TABLE draw_event (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    release_id  BIGINT       NOT NULL REFERENCES product_release (id) ON DELETE CASCADE,
    entry_id    BIGINT       REFERENCES draw_entry (id) ON DELETE CASCADE,
    event       VARCHAR(20)  NOT NULL,
    detail      VARCHAR(300),
    actor_id    BIGINT       REFERENCES app_user (id) ON DELETE SET NULL,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT draw_event_kind CHECK (event IN ('ENTERED', 'CHANGED', 'WITHDRAWN', 'DRAWN', 'WON', 'WAITLISTED',
        'OFFERED', 'PURCHASED', 'EXPIRED', 'NOT_SELECTED', 'CLOSED'))
);
CREATE INDEX draw_event_release_idx ON draw_event (release_id, id);

CREATE FUNCTION draw_event_append_only() RETURNS trigger AS $$
BEGIN
    IF TG_OP = 'UPDATE' THEN
        RAISE EXCEPTION 'draw_event is append-only';
    END IF;
    -- Deleting is allowed only through ON DELETE CASCADE when an unused draw release is removed.
    RETURN OLD;
END;
$$ LANGUAGE plpgsql;
CREATE TRIGGER draw_event_no_update BEFORE UPDATE ON draw_event FOR EACH ROW EXECUTE FUNCTION draw_event_append_only();

-- The draw rules, published at /help/draws and flagged for legal review like the other policy pages.
ALTER TABLE content_page DROP CONSTRAINT content_page_slug_check;
ALTER TABLE content_page ADD CONSTRAINT content_page_slug_check CHECK (slug IN ('shipping', 'returns', 'privacy', 'terms', 'draws'));
INSERT INTO content_page (slug, title, body) VALUES ('draws', 'Release draw rules', '## Who can enter
Draws are open to Block & Sole members with a confirmed email address. You must be signed in to enter. Staff accounts cannot enter.

## How to enter
Choose your size on the release page and enter while the draw is open. You can change your size or withdraw until the draw closes. Each account can enter a draw once.

## How winners are chosen
When entries close, a computer draws every entry for each size in a random order using a secure random number generator. Every entry for a size has the same chance. Nobody at Block & Sole can choose or change the winners, and running the draw again changes nothing.
The first entries in the order win, one pair each, for as many pairs as we have in that size. Everyone else is put on that size''s waitlist in the same random order.

## Paying for your pair
If you win, we hold one pair for you for 24 hours and add it to your bag. Check out as usual before the time in your email. The release''s pairs-per-customer limit still applies.
If you do not pay in time, the pair goes to the next person on the waitlist, who also gets 24 hours.

## After the draw
When every held pair is paid for or the waitlist ends, we tell everyone who did not get a pair. Any pairs left then go on sale first come, first served.

## Questions
Questions about a draw? Contact us before the draw closes.');

INSERT INTO footer_link (column_key, label, href, position)
SELECT 'HELP', 'Draw rules', '/help/draws', COALESCE(MAX(position), 0) + 1 FROM footer_link WHERE column_key = 'HELP';
