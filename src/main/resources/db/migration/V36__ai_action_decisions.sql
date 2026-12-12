ALTER TABLE ai_action_proposals
    ADD COLUMN resolved_at TIMESTAMPTZ,
    ADD COLUMN result_payload TEXT,
    ADD COLUMN error_code VARCHAR(100),
    ADD COLUMN version BIGINT NOT NULL DEFAULT 0,
    ADD CONSTRAINT ck_ai_action_status CHECK (status IN ('PENDING_CONFIRMATION','EXECUTED','REJECTED','EXPIRED','STALE','FAILED')),
    ADD CONSTRAINT ck_ai_action_resolution CHECK (
        (status = 'PENDING_CONFIRMATION' AND resolved_at IS NULL AND result_payload IS NULL AND error_code IS NULL) OR
        (status = 'EXECUTED' AND resolved_at IS NOT NULL AND result_payload IS NOT NULL AND error_code IS NULL) OR
        (status = 'REJECTED' AND resolved_at IS NOT NULL AND result_payload IS NULL AND error_code IS NULL) OR
        (status IN ('EXPIRED','STALE','FAILED') AND resolved_at IS NOT NULL AND result_payload IS NULL AND error_code IS NOT NULL)
    ),
    ADD CONSTRAINT ck_ai_action_resolution_time CHECK (resolved_at IS NULL OR resolved_at >= created_at),
    ADD CONSTRAINT ck_ai_action_error CHECK (error_code IS NULL OR error_code ~ '^[A-Z][A-Z0-9_]{0,99}$'),
    ADD CONSTRAINT ck_ai_action_result CHECK (result_payload IS NULL OR jsonb_typeof(CAST(result_payload AS jsonb)) = 'object');
