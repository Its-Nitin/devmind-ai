package com.devmind.impact.internal.domain;

import java.util.Objects;

/**
 * Something the analysis couldn't check, reported as such rather than as "no change" or "no risk" (architecture §9).
 *
 * @param detail the facts, as a sentence
 */
public record Unknown(Kind kind, String detail) {

    /** What couldn't be checked. */
    public enum Kind {
        /** Files left out of indexing can't be compared. */
        EXCLUDED_FILES,
        /** A traversal limit cut the impact, or changed symbols weren't walked. */
        IMPACT_TRUNCATED,
        /** An endpoint's HTTP mapping may be declared in a type the index doesn't have. */
        HTTP_MAPPING_NOT_INDEXED
    }

    public Unknown {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(detail, "detail");
    }
}
