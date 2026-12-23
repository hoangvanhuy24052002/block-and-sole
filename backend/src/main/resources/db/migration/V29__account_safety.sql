-- Review findings I32, I33, I35 and I40 (D147).

-- Goes up when every sign-in of an account must end. A session remembers the number it started with, so an old
-- one stops working even when Redis could not be reached to delete it.
ALTER TABLE app_user ADD COLUMN session_epoch INTEGER NOT NULL DEFAULT 0;

-- Wrong staff codes, counted here as well as in Redis: the limit must hold while Redis is down.
ALTER TABLE user_mfa ADD COLUMN failed_codes INTEGER NOT NULL DEFAULT 0 CHECK (failed_codes >= 0);
ALTER TABLE user_mfa ADD COLUMN locked_until TIMESTAMPTZ;

-- Consent and support history: no deleting either (V21 and V20 only refused changes).
CREATE FUNCTION history_no_delete() RETURNS trigger LANGUAGE plpgsql AS $fn$
BEGIN
    RAISE EXCEPTION '% is append-only', TG_TABLE_NAME;
END $fn$;
CREATE TRIGGER consent_event_no_delete BEFORE DELETE ON consent_event FOR EACH ROW EXECUTE FUNCTION history_no_delete();
CREATE TRIGGER consent_event_no_truncate BEFORE TRUNCATE ON consent_event FOR EACH STATEMENT EXECUTE FUNCTION history_no_delete();
CREATE TRIGGER support_event_no_delete BEFORE DELETE ON support_event FOR EACH ROW EXECUTE FUNCTION history_no_delete();
CREATE TRIGGER support_event_no_truncate BEFORE TRUNCATE ON support_event FOR EACH STATEMENT EXECUTE FUNCTION history_no_delete();

-- The audit log stays append-only, with the one change forgetting a customer needs (D113): the sentence about that
-- customer, which holds their name, becomes this fixed text. Who did what and when stays.
CREATE OR REPLACE FUNCTION audit_log_append_only() RETURNS trigger LANGUAGE plpgsql AS $fn$
BEGIN
    IF TG_OP = 'UPDATE' THEN
        IF OLD.entity_type = 'customer' AND NEW.summary = 'Details removed: the customer deleted their account'
           AND (to_jsonb(NEW) - 'summary') = (to_jsonb(OLD) - 'summary') THEN
            RETURN NEW;
        END IF;
    END IF;
    RAISE EXCEPTION 'audit_log is append-only';
END $fn$;
