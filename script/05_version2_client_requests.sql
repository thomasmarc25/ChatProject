-- Apply after 01_schema.sql on fresh databases, or once on an existing database.
-- Existing rows keep their IDs, content and relationships.
BEGIN;

ALTER TABLE direct_messages ADD COLUMN IF NOT EXISTS client_request_id UUID;
CREATE UNIQUE INDEX IF NOT EXISTS uq_direct_messages_client_request
    ON direct_messages (sender_id, client_request_id);

ALTER TABLE chat_groups ADD COLUMN IF NOT EXISTS client_request_id UUID;
CREATE UNIQUE INDEX IF NOT EXISTS uq_chat_groups_client_request
    ON chat_groups (created_by, client_request_id);

ALTER TABLE group_messages ADD COLUMN IF NOT EXISTS client_request_id UUID;
CREATE UNIQUE INDEX IF NOT EXISTS uq_group_messages_client_request
    ON group_messages (group_id, sender_id, client_request_id);

COMMIT;
