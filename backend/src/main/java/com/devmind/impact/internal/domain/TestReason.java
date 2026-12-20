package com.devmind.impact.internal.domain;

import java.util.ArrayList;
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
            case REACHES -> "calls " + changedSymbolKey + " via " + describePath();
        };
    }

    /** The walk went from the change outward, so the test is at the far end: read the path back from there. */
    private String describePath() {
        List<String> nodes = new ArrayList<>(List.of(changedSymbolKey));
        List<String> arrows = new ArrayList<>();
        for (PathHop hop : path) {
            String current = nodes.getLast();
            boolean towardChange = hop.targetKey().equals(current); // the edge points at what we came from
            nodes.add(towardChange ? hop.sourceKey() : hop.targetKey());
            arrows.add(towardChange ? " -" + hop.relation() + "-> " : " <-" + hop.relation() + "- ");
        }
        StringBuilder text = new StringBuilder(nodes.getLast());
        for (int i = arrows.size() - 1; i >= 0; i--) {
            text.append(arrows.get(i)).append(nodes.get(i));
        }
        return text.toString();
    }
}
