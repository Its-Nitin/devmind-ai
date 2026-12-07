-- M4 step 6: chat conversations about one project (architecture §4). A conversation belongs to one user and one
-- project; each message records the revision it was asked at (API-7, DB-7). An ASSISTANT message keeps the validated
-- answer (citations resolved server-side, ADR-0008) as jsonb, and links to the llm_call that produced it, if a model
-- was called at all: a question gated before the model (AI-9) has none.
--
-- user_id references app_user(public_id), like project.owner_id (V2): the qa module only knows the identity module's
-- public UserId, and the FK still enforces integrity.

CREATE TABLE conversation (
    id         bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    public_id  uuid        NOT NULL UNIQUE,
    project_id bigint      NOT NULL REFERENCES project (id) ON DELETE CASCADE,
    user_id    uuid        NOT NULL REFERENCES app_user (public_id) ON DELETE CASCADE,
    created_at timestamptz NOT NULL
);
-- Also the project_id FK index (leading column); serves the owner's list, newest first.
CREATE INDEX conversation_project_idx ON conversation (project_id, created_at);
CREATE INDEX conversation_user_idx    ON conversation (user_id);

CREATE TABLE chat_message (
    id              bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    conversation_id bigint      NOT NULL REFERENCES conversation (id) ON DELETE CASCADE,
    role            text        NOT NULL CHECK (role IN ('USER', 'ASSISTANT')),
    -- The question, or the answer text; an answer without text stores its mode.
    content         text        NOT NULL CHECK (char_length(content) BETWEEN 1 AND 20000),
    revision_id     bigint      NOT NULL REFERENCES repository_revision (id) ON DELETE CASCADE,
    -- The validated answer of an ASSISTANT message; never set on a USER message.
    answer          jsonb,
    llm_call_id     bigint      REFERENCES llm_call (id) ON DELETE SET NULL,
    created_at      timestamptz NOT NULL,
    CONSTRAINT chat_message_answer_ck CHECK ((role = 'ASSISTANT') = (answer IS NOT NULL)),
    CONSTRAINT chat_message_llm_call_ck CHECK (role = 'ASSISTANT' OR llm_call_id IS NULL)
);
-- Also the conversation_id FK index (leading column).
CREATE INDEX chat_message_conv_idx     ON chat_message (conversation_id, created_at, id);
CREATE INDEX chat_message_revision_idx ON chat_message (revision_id);
CREATE INDEX chat_message_llm_idx      ON chat_message (llm_call_id);
