package com.devmind.impact.internal.domain;

import com.devmind.indexing.RevisionSnapshotApi.RevisionSymbol;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * A symbol that differs between the base and head revisions.
 *
 * @param symbolKey the head key; the base key for {@link ChangeType#DELETED}
 * @param base the base symbol; null for {@link ChangeType#ADDED}
 * @param head the head symbol; null for {@link ChangeType#DELETED}
 */
public record ChangedSymbol(
        String symbolKey,
        ChangeType changeType,
        @Nullable RevisionSymbol base,
        @Nullable RevisionSymbol head) {

    /** @throws IllegalArgumentException if a side the change type needs is missing */
    public ChangedSymbol {
        Objects.requireNonNull(symbolKey, "symbolKey");
        Objects.requireNonNull(changeType, "changeType");
        boolean valid = switch (changeType) {
            case ADDED -> base == null && head != null;
            case DELETED -> base != null && head == null;
            case MODIFIED, SIGNATURE_CHANGED -> base != null && head != null;
        };
        if (!valid) {
            throw new IllegalArgumentException(changeType + " needs other sides for " + symbolKey);
        }
    }

    /** The side the symbol is read from: head, unless it was deleted. */
    public Side side() {
        return head == null ? Side.BASE : Side.HEAD;
    }

    /** The symbol on {@link #side()}. */
    public RevisionSymbol current() {
        return Objects.requireNonNull(head == null ? base : head);
    }

    /** A side of the change with its symbol. */
    public record Version(Side side, RevisionSymbol symbol) {}

    /** The head symbol, then the base symbol, those that exist: an annotation removed in head still counts. */
    public List<Version> versions() {
        List<Version> versions = new ArrayList<>();
        if (head != null) {
            versions.add(new Version(Side.HEAD, head));
        }
        if (base != null) {
            versions.add(new Version(Side.BASE, base));
        }
        return versions;
    }

    /** The change as a phrase for finding rationales, e.g. {@code com.x.A#f(int) was modified}. */
    public String describe() {
        return switch (changeType) {
            case ADDED -> symbolKey + " was added";
            case MODIFIED -> symbolKey + " was modified";
            case DELETED -> symbolKey + " was deleted";
            case SIGNATURE_CHANGED ->
                symbolKey + " changed its signature (was "
                        + Objects.requireNonNull(base).symbolKey() + ")";
        };
    }
}
