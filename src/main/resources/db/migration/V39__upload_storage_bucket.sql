-- Filled once by UploadBucketBackfill using the existing configured bucket.
-- Deploy this release with the existing buckets BEFORE changing bucket configuration.
ALTER TABLE shared_upload_assets ADD COLUMN storage_bucket VARCHAR(63);
ALTER TABLE court_images ALTER COLUMN storage_key TYPE VARCHAR(255);
