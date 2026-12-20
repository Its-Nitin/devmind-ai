package com.devmind.indexing.internal.domain;

import com.devmind.indexing.EdgeProvenance;
import com.devmind.indexing.EdgeRelation;
import org.jspecify.annotations.Nullable;

/**
 * One relationship found in a revision's source (M5 step 1). A target outside the revision (JDK, libraries) or one
 * that couldn't be resolved has no {@code target}, only a {@code targetRef}; traversal never follows those.
 *
 * @param target null when the target isn't a symbol of the revision
 * @param targetRef the target as text when {@code target} is null: a qualified signature or type name for an external
 *     target, {@code name/argc} for an unresolved call, the written name for an unresolved type
 * @param line the first line of the source symbol where the relationship occurs, 1-based
 */
public record ResolvedEdge(
        SymbolRef source,
        @Nullable SymbolRef target,
        @Nullable String targetRef,
        EdgeRelation relation,
        EdgeProvenance provenance,
        int line) {

    public ResolvedEdge {
        if (target == null && targetRef == null) {
            throw new IllegalArgumentException("an edge needs a target symbol or a target reference");
        }
    }
}
