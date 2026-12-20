package com.devmind.indexing;

/** {@code symbol_edge.relation} (ADR-0004, M5 step 1); public since step 4, for the graph API. The values match the column's check constraint. */
public enum EdgeRelation {
    CALLS,
    IMPORTS,
    EXTENDS,
    IMPLEMENTS,
    /** Implementation method → the method it overrides; added in M5 step 2. */
    OVERRIDES,
    /** A type used in a declaration or a body: fields, parameters, returns, locals, casts, type arguments. */
    REFERENCES,
    /** Frontend → backend endpoint; M8. */
    HTTP_CALLS
}
