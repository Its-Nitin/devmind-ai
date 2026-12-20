package com.devmind.impact.internal.domain;

/** How a symbol changed between the base and head revisions. Matches {@code changed_symbol.change_type} (step 9). */
public enum ChangeType {
    ADDED,
    MODIFIED,
    DELETED,
    /** Same parent and name, other parameter types: the {@code symbol_key} changed. */
    SIGNATURE_CHANGED
}
