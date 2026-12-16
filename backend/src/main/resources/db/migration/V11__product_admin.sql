-- Phase 7b: admin product management, image manager clean-up and brand logos.

-- ---------------------------------------------------------------------------------------------
-- Deleted product images: the row is hidden at once (deleted_at); ImageCleanupJob removes the file
-- later and records when (file_removed_at). The row stays as history for the audit log.
-- ---------------------------------------------------------------------------------------------
ALTER TABLE product_image
    ADD COLUMN deleted_by      VARCHAR(120),
    ADD COLUMN file_removed_at TIMESTAMPTZ,
    ADD CONSTRAINT product_image_removed_after_delete CHECK (file_removed_at IS NULL OR deleted_at IS NOT NULL);
CREATE INDEX product_image_cleanup_idx ON product_image (deleted_at)
    WHERE deleted_at IS NOT NULL AND file_removed_at IS NULL;

-- ---------------------------------------------------------------------------------------------
-- Brand logos: stored through StorageService like product images. Logos are only added with the
-- brand's permission (spec section 6), so the permission note is required with every logo.
-- ---------------------------------------------------------------------------------------------
ALTER TABLE brand
    ADD COLUMN logo_storage_provider VARCHAR(20) CHECK (logo_storage_provider IN ('LOCAL', 'CLOUDINARY')),
    ADD COLUMN logo_storage_key      VARCHAR(300),
    ADD COLUMN logo_width            INT CHECK (logo_width > 0),
    ADD COLUMN logo_height           INT CHECK (logo_height > 0),
    ADD COLUMN logo_format           VARCHAR(10) CHECK (logo_format IN ('jpeg', 'png', 'webp')),
    ADD COLUMN logo_permission       VARCHAR(300);

UPDATE brand SET logo_url = NULL WHERE logo_storage_key IS NULL;

ALTER TABLE brand
    ADD CONSTRAINT brand_logo_complete CHECK (
        (logo_storage_key IS NULL AND logo_url IS NULL AND logo_storage_provider IS NULL AND logo_width IS NULL
            AND logo_height IS NULL AND logo_format IS NULL AND logo_permission IS NULL)
        OR (logo_storage_key IS NOT NULL AND logo_url IS NOT NULL AND logo_storage_provider IS NOT NULL
            AND logo_width IS NOT NULL AND logo_height IS NOT NULL AND logo_format IS NOT NULL
            AND COALESCE(TRIM(logo_permission), '') <> ''));

-- Admin product list: filter by status and brand, newest edits first.
CREATE INDEX product_updated_idx ON product (updated_at DESC);
