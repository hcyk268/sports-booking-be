-- NULL keeps existing staging and READY objects in their original provider bucket.
-- New R2 uploads persist the private bucket used for their entire workspace lifecycle.
ALTER TABLE shared_upload_assets ADD COLUMN workspace_bucket VARCHAR(63);
