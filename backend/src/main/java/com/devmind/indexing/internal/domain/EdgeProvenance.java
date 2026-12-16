package com.devmind.indexing.internal.domain;

/** {@code symbol_edge.provenance}: how an edge was found (ADR-0004). The values match the column's check constraint. */
public enum EdgeProvenance {
    /** The symbol solver resolved the target. */
    STATIC_RESOLVED,
    /** Resolution failed, and exactly one symbol of the revision matched by name (and arity, for calls). */
    STATIC_NAME_MATCH,
    /** A rule, not a resolution: interface → implementation when several exist (step 2), URL matching (M8). */
    HEURISTIC,
    /** Never followed by traversal unless asked for (AI-12). Not produced in M5. */
    LLM_INFERRED
}
