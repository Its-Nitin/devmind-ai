package com.devmind.retrieval;

import java.util.Objects;

/**
 * Why graph expansion added an evidence item (M5 step 4): how it relates to the seed item it was added after, read as
 * "this item {@code relation} {@code evidenceId}". For example {@code CALLS E2} for a caller of E2's method.
 *
 * @param relation the item's relation to the seed
 * @param evidenceId the seed's evidence ID
 */
public record Via(Relation relation, String evidenceId) {

    /** @throws NullPointerException if a component is null */
    public Via {
        Objects.requireNonNull(relation, "relation");
        Objects.requireNonNull(evidenceId, "evidenceId");
    }

    /** The item's relation to its seed, from a {@code CALLS} or {@code OVERRIDES} edge read from either end. */
    public enum Relation {
        /** The item calls the seed. */
        CALLS,
        /** The seed calls the item. */
        CALLED_BY,
        /** The item overrides or implements the seed. */
        OVERRIDES,
        /** The seed overrides or implements the item. */
        OVERRIDDEN_BY
    }

    /** The label in prompts and reports, e.g. {@code CALLED_BY E2}. */
    public String label() {
        return relation.name() + " " + evidenceId;
    }
}
