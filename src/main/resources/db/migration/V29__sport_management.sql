ALTER TABLE sports
    ADD COLUMN status VARCHAR(8) NOT NULL DEFAULT 'ACTIVE'
        CHECK (status IN ('ACTIVE', 'INACTIVE')),
    ADD COLUMN image_upload_id UUID UNIQUE REFERENCES shared_upload_assets(id);

CREATE INDEX ix_courts_sport_id ON courts(sport_id);
