ALTER TABLE ai_conversations ADD COLUMN initial_client_message_id UUID;
CREATE UNIQUE INDEX uq_ai_conversation_initial_request ON ai_conversations(owner_id, initial_client_message_id)
    WHERE initial_client_message_id IS NOT NULL;

CREATE UNIQUE INDEX IF NOT EXISTS uq_ai_run_active ON ai_chat_runs(conversation_id)
    WHERE status IN ('PENDING', 'RUNNING');
CREATE UNIQUE INDEX IF NOT EXISTS uq_ai_message_user_run ON ai_messages(run_id) WHERE role = 'USER';
