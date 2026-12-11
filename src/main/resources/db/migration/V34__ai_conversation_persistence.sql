CREATE TABLE ai_conversations (
    id UUID PRIMARY KEY,
    owner_id UUID NOT NULL REFERENCES users(id),
    state JSONB NOT NULL DEFAULT '{}',
    last_message_sequence BIGINT NOT NULL DEFAULT 0,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_ai_conversation_owner UNIQUE (id, owner_id),
    CONSTRAINT ck_ai_conversation_state CHECK (jsonb_typeof(state) = 'object'),
    CONSTRAINT ck_ai_conversation_sequence CHECK (last_message_sequence >= 0)
);

CREATE TABLE ai_chat_runs (
    id UUID PRIMARY KEY,
    conversation_id UUID NOT NULL REFERENCES ai_conversations(id),
    client_message_id UUID NOT NULL,
    request_hash VARCHAR(64) NOT NULL,
    status VARCHAR(20) NOT NULL,
    started_at TIMESTAMPTZ,
    finished_at TIMESTAMPTZ,
    error_code VARCHAR(100),
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_ai_run_client_message UNIQUE (conversation_id, client_message_id),
    CONSTRAINT uq_ai_run_conversation UNIQUE (id, conversation_id),
    CONSTRAINT ck_ai_run_hash CHECK (request_hash ~ '^[0-9a-f]{64}$'),
    CONSTRAINT ck_ai_run_status CHECK (status IN ('PENDING', 'RUNNING', 'COMPLETED', 'FAILED', 'CANCELLED')),
    CONSTRAINT ck_ai_run_lifecycle CHECK (
        (status = 'PENDING' AND started_at IS NULL AND finished_at IS NULL AND error_code IS NULL) OR
        (status = 'RUNNING' AND started_at IS NOT NULL AND finished_at IS NULL AND error_code IS NULL) OR
        (status = 'COMPLETED' AND started_at IS NOT NULL AND finished_at IS NOT NULL AND error_code IS NULL) OR
        (status = 'FAILED' AND finished_at IS NOT NULL AND error_code IS NOT NULL) OR
        (status = 'CANCELLED' AND finished_at IS NOT NULL AND error_code IS NULL)
    ),
    CONSTRAINT ck_ai_run_time CHECK (started_at IS NULL OR finished_at IS NULL OR finished_at >= started_at),
    CONSTRAINT ck_ai_run_error_code CHECK (error_code IS NULL OR error_code ~ '^[A-Z][A-Z0-9_]{0,99}$')
);

CREATE TABLE ai_messages (
    id UUID PRIMARY KEY,
    conversation_id UUID NOT NULL,
    run_id UUID NOT NULL,
    sequence_number BIGINT NOT NULL,
    role VARCHAR(20) NOT NULL,
    content TEXT,
    tool_call_id VARCHAR(200),
    metadata JSONB NOT NULL DEFAULT '{}',
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_ai_message_run FOREIGN KEY (run_id, conversation_id) REFERENCES ai_chat_runs(id, conversation_id),
    CONSTRAINT uq_ai_message_sequence UNIQUE (conversation_id, sequence_number),
    CONSTRAINT ck_ai_message_sequence CHECK (sequence_number > 0),
    CONSTRAINT ck_ai_message_role CHECK (role IN ('USER', 'ASSISTANT', 'TOOL')),
    CONSTRAINT ck_ai_message_metadata CHECK (jsonb_typeof(metadata) = 'object'),
    CONSTRAINT ck_ai_message_content CHECK (
        (content IS NOT NULL AND length(btrim(content)) > 0) OR metadata <> '{}'::jsonb
    ),
    CONSTRAINT ck_ai_message_user_content CHECK (role <> 'USER' OR (content IS NOT NULL AND length(btrim(content)) > 0)),
    CONSTRAINT ck_ai_message_tool_call CHECK (
        (role = 'TOOL' AND tool_call_id IS NOT NULL AND length(btrim(tool_call_id)) > 0) OR
        (role <> 'TOOL' AND tool_call_id IS NULL)
    )
);

CREATE TABLE ai_context_snapshots (
    id UUID PRIMARY KEY,
    conversation_id UUID NOT NULL UNIQUE REFERENCES ai_conversations(id),
    summary TEXT NOT NULL,
    covered_through_sequence BIGINT NOT NULL,
    estimated_tokens INTEGER NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_ai_snapshot_boundary FOREIGN KEY (conversation_id, covered_through_sequence)
        REFERENCES ai_messages(conversation_id, sequence_number),
    CONSTRAINT ck_ai_snapshot_summary CHECK (length(btrim(summary)) > 0),
    CONSTRAINT ck_ai_snapshot_boundary CHECK (covered_through_sequence > 0),
    CONSTRAINT ck_ai_snapshot_tokens CHECK (estimated_tokens >= 0)
);

ALTER TABLE ai_action_proposals
    ADD COLUMN conversation_id UUID,
    ADD COLUMN run_id UUID,
    ADD CONSTRAINT ck_ai_action_run_pair CHECK ((conversation_id IS NULL) = (run_id IS NULL)),
    ADD CONSTRAINT fk_ai_action_run FOREIGN KEY (run_id, conversation_id) REFERENCES ai_chat_runs(id, conversation_id),
    ADD CONSTRAINT fk_ai_action_owner FOREIGN KEY (conversation_id, customer_id) REFERENCES ai_conversations(id, owner_id);
