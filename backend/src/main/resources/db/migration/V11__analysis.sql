-- M5 step 9: change-impact analyses between two READY revisions of a project (architecture §9). An ANALYSIS job
-- computes the report; this stores it. Both revisions were READY at submit; deleting either deletes the analysis.
--
-- Owner decisions 2026-12-22, beyond the plan's SQL:
-- * analysis_run.job_id is UNIQUE: the job is idempotent per (base, head, config), and two identical submits that
--   get the same job must not create two analyses.
-- * Symbols are per blob and shared between revisions, so one code_symbol id can be reached in base and in head:
--   impacted_symbol is keyed by side as well.
-- * changed_symbol and impacted_symbol keep a snapshot of each symbol (key, kind, path, lines) as it was in its
--   revision at analysis time, so a report is read from these tables alone.
-- * risk_finding.category is checked against the seven categories (DB-3).

CREATE TABLE analysis_run (
    id               bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    public_id        uuid        NOT NULL UNIQUE,
    project_id       bigint      NOT NULL REFERENCES project (id) ON DELETE CASCADE,
    base_revision_id bigint      NOT NULL REFERENCES repository_revision (id) ON DELETE CASCADE,
    head_revision_id bigint      NOT NULL REFERENCES repository_revision (id) ON DELETE CASCADE,
    -- As the user gave them; the revisions hold the full SHAs.
    base_ref         text        NOT NULL CHECK (char_length(base_ref) BETWEEN 1 AND 200),
    head_ref         text        NOT NULL CHECK (char_length(head_ref) BETWEEN 1 AND 200),
    status           text        NOT NULL CHECK (status IN ('QUEUED', 'RUNNING', 'SUCCEEDED', 'FAILED')),
    job_id           bigint      REFERENCES job (id) ON DELETE SET NULL,
    -- devmind.impact.* and the prompt the run used.
    config           jsonb       NOT NULL,
    -- Files, counts, recommended and untested tests, unknowns, warnings, the AI analysis, timings.
    summary          jsonb       NOT NULL DEFAULT '{}'::jsonb,
    created_at       timestamptz NOT NULL,
    finished_at      timestamptz
);
CREATE INDEX analysis_run_project_idx ON analysis_run (project_id);
CREATE INDEX analysis_run_base_idx ON analysis_run (base_revision_id);
CREATE INDEX analysis_run_head_idx ON analysis_run (head_revision_id);
CREATE UNIQUE INDEX analysis_run_job_uk ON analysis_run (job_id);

CREATE TABLE changed_symbol (
    analysis_run_id bigint  NOT NULL REFERENCES analysis_run (id) ON DELETE CASCADE,
    -- The head key; the base key for DELETED.
    symbol_key      text    NOT NULL,
    change_type     text    NOT NULL CHECK (change_type IN ('ADDED', 'MODIFIED', 'DELETED', 'SIGNATURE_CHANGED')),
    base_symbol_id  bigint  REFERENCES code_symbol (id) ON DELETE CASCADE,
    head_symbol_id  bigint  REFERENCES code_symbol (id) ON DELETE CASCADE,
    -- For SIGNATURE_CHANGED, the key before the change; null otherwise.
    base_symbol_key text,
    -- The symbol on its current side: head, or base for DELETED.
    kind            text    NOT NULL,
    path            text    NOT NULL,
    start_line      int     NOT NULL CHECK (start_line >= 1),
    end_line        int     NOT NULL CHECK (end_line >= start_line),
    is_test         boolean NOT NULL,
    -- Report order: by path, then line.
    ordinal         int     NOT NULL,
    PRIMARY KEY (analysis_run_id, symbol_key),
    CHECK ((base_symbol_id IS NULL) = (change_type = 'ADDED')),
    CHECK ((head_symbol_id IS NULL) = (change_type = 'DELETED'))
);
CREATE INDEX changed_symbol_base_idx ON changed_symbol (base_symbol_id);
CREATE INDEX changed_symbol_head_idx ON changed_symbol (head_symbol_id);

CREATE TABLE impacted_symbol (
    analysis_run_id bigint  NOT NULL REFERENCES analysis_run (id) ON DELETE CASCADE,
    -- The revision it was reached in: head, or base for what used a deleted symbol.
    side            text    NOT NULL CHECK (side IN ('BASE', 'HEAD')),
    symbol_id       bigint  NOT NULL REFERENCES code_symbol (id) ON DELETE CASCADE,
    symbol_key      text    NOT NULL,
    kind            text    NOT NULL,
    path            text    NOT NULL,
    start_line      int     NOT NULL CHECK (start_line >= 1),
    end_line        int     NOT NULL CHECK (end_line >= start_line),
    depth           int     NOT NULL CHECK (depth >= 1),
    -- {"seed": changed symbol key, "hops": [{sourceId, sourceKey, targetId, targetKey, relation, provenance}]},
    -- each edge in its own direction, in walk order from the seed.
    via_path        jsonb   NOT NULL,
    is_test         boolean NOT NULL,
    PRIMARY KEY (analysis_run_id, side, symbol_id)
);
CREATE INDEX impacted_symbol_symbol_idx ON impacted_symbol (symbol_id);

CREATE TABLE risk_finding (
    id                bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    analysis_run_id   bigint NOT NULL REFERENCES analysis_run (id) ON DELETE CASCADE,
    category          text   NOT NULL CHECK (category IN ('API_COMPATIBILITY', 'BROKEN_REFERENCE', 'TEST_GAP',
                                                          'SECURITY', 'DATA_INTEGRITY', 'API_CONTRACT',
                                                          'BLAST_RADIUS')),
    severity          text   NOT NULL CHECK (severity IN ('LOW', 'MEDIUM', 'HIGH')),
    confidence        text   NOT NULL CHECK (confidence IN ('LOW', 'MEDIUM', 'HIGH')),
    basis             text   NOT NULL CHECK (basis IN ('VERIFIED', 'INFERRED')),
    title             text   NOT NULL,
    -- VERIFIED: from a template. INFERRED: the model's text, untrusted, shown as its claim (AI-12).
    rationale         text   NOT NULL,
    -- [{side, symbolKey (nullable), path, startLine, endLine}], never empty.
    evidence          jsonb  NOT NULL,
    -- Checks tied to this finding (the model's, for INFERRED); report-level tests are in summary.
    recommended_tests jsonb  NOT NULL DEFAULT '[]'::jsonb,
    -- INFERRED: the prompt that produced it. VERIFIED: empty.
    validation        jsonb  NOT NULL DEFAULT '{}'::jsonb,
    -- Report order: VERIFIED rule by rule, then INFERRED by severity.
    ordinal           int    NOT NULL
);
CREATE INDEX risk_finding_run_idx ON risk_finding (analysis_run_id);
