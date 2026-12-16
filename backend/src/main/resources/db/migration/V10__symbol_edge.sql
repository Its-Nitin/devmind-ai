-- M5 step 1: relationships between symbols (ADR-0004, architecture §4.1). Symbols are per blob and shared between
-- revisions, but which symbol a call resolves to depends on the whole revision, so edges are per revision and every
-- read filters on revision_id (DB-7). An index run deletes and rewrites its revision's edges in one transaction.
-- A target outside the revision (JDK, libraries) or an unresolved one has no target_symbol_id, only target_ref
-- (a qualified signature, a type name, or name/argc); traversal never follows those.

CREATE TABLE symbol_edge (
    id               bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    revision_id      bigint NOT NULL REFERENCES repository_revision (id) ON DELETE CASCADE,
    source_symbol_id bigint NOT NULL REFERENCES code_symbol (id) ON DELETE CASCADE,
    target_symbol_id bigint REFERENCES code_symbol (id) ON DELETE CASCADE,
    target_ref       text,
    relation         text   NOT NULL CHECK (relation IN ('CALLS', 'IMPORTS', 'EXTENDS', 'IMPLEMENTS', 'OVERRIDES',
                                                         'REFERENCES', 'HTTP_CALLS')),
    provenance       text   NOT NULL CHECK (provenance IN ('STATIC_RESOLVED', 'STATIC_NAME_MATCH', 'HEURISTIC',
                                                           'LLM_INFERRED')),
    -- First line of the relationship within the source symbol, 1-based; repeats within a symbol are one edge.
    line             int    NOT NULL CHECK (line >= 1),
    CONSTRAINT symbol_edge_target_check CHECK (target_symbol_id IS NOT NULL OR target_ref IS NOT NULL)
);
-- Outgoing and incoming edges within a revision (traversal, M5 step 3); the first also serves the revision FK.
CREATE INDEX symbol_edge_src_idx ON symbol_edge (revision_id, source_symbol_id);
CREATE INDEX symbol_edge_tgt_idx ON symbol_edge (revision_id, target_symbol_id);
-- Cascade deletes of symbols (DB-2).
CREATE INDEX symbol_edge_source_fk_idx ON symbol_edge (source_symbol_id);
CREATE INDEX symbol_edge_target_fk_idx ON symbol_edge (target_symbol_id);
