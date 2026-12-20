package com.devmind.impact.internal.domain;

import com.devmind.indexing.EdgeProvenance;
import com.devmind.indexing.EdgeRelation;
import java.util.Objects;

/**
 * An edge of an impact path, in its own direction (source → target), whichever way the walk went.
 *
 * @param sourceId internal {@code code_symbol} ID of the source
 * @param targetId internal ID of the target
 */
public record PathHop(
        long sourceId,
        String sourceKey,
        long targetId,
        String targetKey,
        EdgeRelation relation,
        EdgeProvenance provenance) {

    public PathHop {
        Objects.requireNonNull(sourceKey, "sourceKey");
        Objects.requireNonNull(targetKey, "targetKey");
        Objects.requireNonNull(relation, "relation");
        Objects.requireNonNull(provenance, "provenance");
    }
}
