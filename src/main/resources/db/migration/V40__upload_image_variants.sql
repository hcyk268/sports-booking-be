-- Original keys/metadata remain unchanged; existing images have no renditions until reprocessed.
ALTER TABLE shared_upload_assets ADD COLUMN image_variants JSONB NOT NULL DEFAULT '{}'::jsonb;
ALTER TABLE shared_upload_assets ADD CONSTRAINT ck_upload_image_variants_object
    CHECK (jsonb_typeof(image_variants) = 'object');
