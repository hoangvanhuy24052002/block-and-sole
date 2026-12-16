-- Phase 7a: audit log for every admin change. Append-only: nobody can edit or delete an entry.

CREATE TABLE audit_log (
    id           BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    occurred_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    -- Accounts are never hard-deleted while they have audit entries (account deletion anonymises, Phase 16).
    actor_id     BIGINT       NOT NULL REFERENCES app_user (id) ON DELETE RESTRICT,
    -- The actor's name when it happened, so the log reads the same after a rename. Never the email address.
    actor_name   VARCHAR(130) NOT NULL,
    action       VARCHAR(60)  NOT NULL CHECK (action ~ '^[a-z][a-z-]*\.[a-z][a-z-]*$'),
    entity_type  VARCHAR(40)  NOT NULL,
    entity_id    VARCHAR(60)  NOT NULL,
    summary      VARCHAR(300) NOT NULL,
    before_data  JSONB,
    after_data   JSONB,
    request_id   VARCHAR(64)
);
CREATE INDEX audit_log_occurred_idx ON audit_log (occurred_at DESC, id DESC);
CREATE INDEX audit_log_entity_idx ON audit_log (entity_type, entity_id);
CREATE INDEX audit_log_actor_idx ON audit_log (actor_id);

CREATE FUNCTION audit_log_append_only() RETURNS trigger AS $$
BEGIN
    RAISE EXCEPTION 'audit_log is append-only';
END;
$$ LANGUAGE plpgsql;
CREATE TRIGGER audit_log_no_update BEFORE UPDATE OR DELETE ON audit_log
    FOR EACH ROW EXECUTE FUNCTION audit_log_append_only();
CREATE TRIGGER audit_log_no_truncate BEFORE TRUNCATE ON audit_log
    FOR EACH STATEMENT EXECUTE FUNCTION audit_log_append_only();
