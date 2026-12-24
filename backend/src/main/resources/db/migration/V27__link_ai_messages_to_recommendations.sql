ALTER TABLE ai_messages
    ADD COLUMN recommendation_id BIGINT REFERENCES ai_recommendations (id) ON DELETE SET NULL;

CREATE UNIQUE INDEX uq_ai_messages_recommendation
    ON ai_messages (recommendation_id)
    WHERE recommendation_id IS NOT NULL;
