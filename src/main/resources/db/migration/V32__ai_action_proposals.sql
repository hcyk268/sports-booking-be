CREATE TABLE ai_action_proposals (
    id UUID PRIMARY KEY,
    customer_id UUID NOT NULL REFERENCES users(id),
    action_type VARCHAR(40) NOT NULL,
    payload TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT ck_ai_proposals_type CHECK (action_type IN ('CREATE_BOOKING', 'CANCEL_BOOKING', 'PAYMENT_CHECKOUT')),
    CONSTRAINT ck_ai_proposals_expiry CHECK (expires_at > created_at)
);