package com.devmind.indexing.internal.domain;

/**
 * Which way a graph traversal follows {@code symbol_edge} rows (M5 step 3). {@code OVERRIDES} edges are followed both
 * ways in either direction, so a call to an interface method reaches its implementations and the reverse.
 */
public enum GraphDirection {
    /** Toward what depends on the seeds (callers, referrers): each edge is followed from its target to its source. */
    IN,
    /** Toward what the seeds depend on (callees, referenced types): each edge is followed from source to target. */
    OUT
}
