package com.devmind.impact.internal.domain;

import java.util.List;
import java.util.Objects;

/**
 * Why a test is recommended.
 *
 * @param changedSymbolKey the changed symbol the test reaches; for {@link Kind#NAMING_CONVENTION}, the changed type
 * @param path for {@link Kind#REACHES}, the edges walked from the change to the test, in walk order; empty otherwise
 */
public record TestReason(Kind kind, String changedSymbolKey, Confidence confidence, List<PathHop> path) {

    /** The rule that recommended the test, strongest evidence first. */
    public enum Kind {
        /** The test itself changed. */
        CHANGED_TEST,
        /** The test transitively uses a changed symbol. */
        REACHES,
        /** The test class is named after a changed type ({@code FooTest}, {@code FooTests}, {@code FooIT}, ...). */
        NAMING_CONVENTION
    }

    public TestReason {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(changedSymbolKey, "changedSymbolKey");
        Objects.requireNonNull(confidence, "confidence");
        path = List.copyOf(path);
    }

    /**
     * The reason as a sentence, e.g. {@code calls com.x.A#f() via com.x.ATest#t() -CALLS-> com.x.A#f()}. An edge
     * walked against its direction reads {@code <-RELATION-}, e.g. {@code I#f() <-OVERRIDES- Impl#f()}.
     */
    public String describe() {
        return switch (kind) {
            case CHANGED_TEST -> "test changed";
            case NAMING_CONVENTION -> "naming convention (" + changedSymbolKey + ")";
            case REACHES -> "calls " + changedSymbolKey + " via " + ImpactPaths.arrows(changedSymbolKey, path);
        };
    }
}
