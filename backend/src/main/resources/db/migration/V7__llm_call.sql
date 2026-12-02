-- M4 step 1: one row per logical chat call (AI-2), written by AuditingChatModelPort in its own transaction. Usage,
-- latency, model, prompt version and outcome only: never prompt or response content (AI-13). Embedding calls don't
-- write rows for now (AI-2 interim scope, coding-standards). A call billed to a project goes when the project does
-- (DB-2); calls that serve no project have no project_id.

CREATE TABLE llm_call (
    id             bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    project_id     bigint      REFERENCES project (id) ON DELETE CASCADE,
    purpose        text        NOT NULL CHECK (purpose ~ '^[a-z0-9][a-z0-9-]{0,62}$'),
    provider       text        NOT NULL CHECK (char_length(provider) BETWEEN 1 AND 50),
    model          text        NOT NULL CHECK (char_length(model) BETWEEN 1 AND 200),
    prompt_id      text        NOT NULL CHECK (prompt_id ~ '^[a-z0-9][a-z0-9-]{0,62}$'),
    prompt_version int         NOT NULL CHECK (prompt_version >= 1),
    -- Null when the provider didn't report it or no response arrived.
    input_tokens   int         CHECK (input_tokens >= 0),
    output_tokens  int         CHECK (output_tokens >= 0),
    latency_ms     int         NOT NULL CHECK (latency_ms >= 0),
    outcome        text        NOT NULL CHECK (outcome IN ('OK', 'REPAIRED', 'INVALID_OUTPUT', 'TIMEOUT', 'ERROR')),
    correlation_id text        NOT NULL CHECK (char_length(correlation_id) BETWEEN 1 AND 100),
    created_at     timestamptz NOT NULL
);
-- Also the project_id FK index.
CREATE INDEX llm_call_project_idx ON llm_call (project_id);
CREATE INDEX llm_call_created_idx ON llm_call (created_at);
