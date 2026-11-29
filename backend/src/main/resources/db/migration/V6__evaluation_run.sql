-- M3 step 5: one row per evaluation run (ADR-0011). The report files in evaluation/reports are the source of truth;
-- this row lets the UI show the latest results (M6) without reading files. A run evaluates one project's revisions,
-- so it belongs to the project and goes when the project does (DB-2).

CREATE TABLE evaluation_run (
    id           bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    project_id   bigint      NOT NULL REFERENCES project (id) ON DELETE CASCADE,
    -- The dataset file as given to the runner, e.g. ../evaluation/datasets/qa-petclinic-rest.yaml.
    dataset      text        NOT NULL CHECK (char_length(dataset) BETWEEN 1 AND 500),
    -- SHA-256 of the dataset file's bytes.
    dataset_hash char(64)    NOT NULL CHECK (dataset_hash ~ '^[0-9a-f]{64}$'),
    -- Q&A (M4) and impact (M5) runs widen this with their own migrations.
    mode         text        NOT NULL CHECK (mode IN ('RETRIEVAL')),
    config_name  text        NOT NULL CHECK (config_name ~ '^[a-z0-9][a-z0-9-]{0,62}$'),
    split        text        NOT NULL CHECK (split IN ('DEV', 'HOLDOUT', 'ALL')),
    -- The full retrieval config the run used (AI-10).
    config       jsonb       NOT NULL,
    -- The report's summary: overall and per-category metrics, latency.
    metrics      jsonb       NOT NULL,
    -- The JSON report's path as written, relative to the backend's working directory.
    report_path  text        NOT NULL CHECK (char_length(report_path) BETWEEN 1 AND 500),
    created_at   timestamptz NOT NULL
);
-- Also serves as the project_id FK index (leading column); "latest results" reads newest first.
CREATE INDEX evaluation_run_project_idx ON evaluation_run (project_id, created_at DESC);
