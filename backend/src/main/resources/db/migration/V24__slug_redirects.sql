-- Phase 16b (D115): old shop addresses keep working. When a product or brand slug or a category path changes,
-- the old one is kept here and leads to whatever the item is called now. A live item with the same slug or path
-- always wins over a redirect.
CREATE TABLE slug_redirect (
    kind       VARCHAR(10)              NOT NULL CHECK (kind IN ('PRODUCT', 'BRAND', 'CATEGORY')),
    old_path   VARCHAR(300)             NOT NULL,
    target_id  BIGINT                   NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    PRIMARY KEY (kind, old_path)
);

CREATE INDEX slug_redirect_target_idx ON slug_redirect (kind, target_id);

CREATE OR REPLACE FUNCTION remember_old_slug() RETURNS trigger LANGUAGE plpgsql AS $fn$
DECLARE
    old_value TEXT;
    new_value TEXT;
BEGIN
    IF TG_ARGV[0] = 'CATEGORY' THEN
        old_value := OLD.path;
        new_value := NEW.path;
    ELSE
        old_value := OLD.slug;
        new_value := NEW.slug;
    END IF;
    IF old_value IS DISTINCT FROM new_value THEN
        INSERT INTO slug_redirect (kind, old_path, target_id)
        VALUES (TG_ARGV[0], old_value, NEW.id)
        ON CONFLICT (kind, old_path) DO UPDATE SET target_id = EXCLUDED.target_id, created_at = now();
    END IF;
    RETURN NEW;
END $fn$;

CREATE TRIGGER product_old_slug AFTER UPDATE OF slug ON product
    FOR EACH ROW EXECUTE FUNCTION remember_old_slug('PRODUCT');
CREATE TRIGGER brand_old_slug AFTER UPDATE OF slug ON brand
    FOR EACH ROW EXECUTE FUNCTION remember_old_slug('BRAND');
CREATE TRIGGER category_old_path AFTER UPDATE OF path ON category
    FOR EACH ROW EXECUTE FUNCTION remember_old_slug('CATEGORY');

-- Deleting an item removes its redirects.
CREATE OR REPLACE FUNCTION forget_old_slugs() RETURNS trigger LANGUAGE plpgsql AS $fn$
BEGIN
    DELETE FROM slug_redirect WHERE kind = TG_ARGV[0] AND target_id = OLD.id;
    RETURN OLD;
END $fn$;

CREATE TRIGGER product_forget_slugs AFTER DELETE ON product
    FOR EACH ROW EXECUTE FUNCTION forget_old_slugs('PRODUCT');
CREATE TRIGGER brand_forget_slugs AFTER DELETE ON brand
    FOR EACH ROW EXECUTE FUNCTION forget_old_slugs('BRAND');
CREATE TRIGGER category_forget_slugs AFTER DELETE ON category
    FOR EACH ROW EXECUTE FUNCTION forget_old_slugs('CATEGORY');
