ALTER TABLE ai_messages
    ADD COLUMN assistant_payload JSONB;

ALTER TABLE ai_messages
    ADD CONSTRAINT chk_ai_messages_assistant_payload_object
        CHECK (assistant_payload IS NULL OR jsonb_typeof(assistant_payload) = 'object');
