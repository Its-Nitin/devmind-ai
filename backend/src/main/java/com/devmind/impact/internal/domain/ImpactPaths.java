package com.devmind.impact.internal.domain;

import com.devmind.indexing.EdgeRelation;
import java.util.ArrayList;
import java.util.List;

/**
 * Impact paths as text. A walk goes from a changed symbol outward, so the dependent symbol is at the far end; both
 * renderings read the path back from there to the change.
 */
public final class ImpactPaths {

    private ImpactPaths() {}

    /**
     * With arrows, e.g. {@code com.x.ATest#t() -CALLS-> com.x.A#f()}. An edge walked against its direction reads
     * {@code <-RELATION-}, e.g. {@code I#f() <-OVERRIDES- Impl#f()}.
     */
    public static String arrows(String changedSymbolKey, List<PathHop> path) {
        Steps steps = steps(changedSymbolKey, path);
        StringBuilder text = new StringBuilder(steps.nodes().getLast());
        for (int i = steps.forward().size() - 1; i >= 0; i--) {
            EdgeRelation relation = steps.relations().get(i);
            text.append(steps.forward().get(i) ? " -" + relation + "-> " : " <-" + relation + "- ")
                    .append(steps.nodes().get(i));
        }
        return text.toString();
    }

    /**
     * In words, from the dependent symbol's point of view, without the symbol itself: {@code CALLS com.x.I#f()
     * OVERRIDDEN_BY com.x.Impl#f()} means "calls I#f(), which Impl#f() overrides". Used where angle brackets can't go,
     * such as an evidence tag's attribute.
     */
    public static String words(String changedSymbolKey, List<PathHop> path) {
        Steps steps = steps(changedSymbolKey, path);
        StringBuilder text = new StringBuilder();
        for (int i = steps.forward().size() - 1; i >= 0; i--) {
            EdgeRelation relation = steps.relations().get(i);
            if (!text.isEmpty()) {
                text.append(' ');
            }
            text.append(steps.forward().get(i) ? relation.name() : inverse(relation))
                    .append(' ')
                    .append(steps.nodes().get(i));
        }
        return text.toString();
    }

    /** The relation read from its target, e.g. {@code CALLED_BY}. */
    static String inverse(EdgeRelation relation) {
        return switch (relation) {
            case CALLS -> "CALLED_BY";
            case IMPORTS -> "IMPORTED_BY";
            case EXTENDS -> "EXTENDED_BY";
            case IMPLEMENTS -> "IMPLEMENTED_BY";
            case OVERRIDES -> "OVERRIDDEN_BY";
            case REFERENCES -> "REFERENCED_BY";
            case HTTP_CALLS -> "HTTP_CALLED_BY";
        };
    }

    /**
     * The nodes from the change outward (the change first), and for each hop its relation and whether the edge points
     * back at the change, i.e. whether the farther node depends on the nearer one through it.
     */
    private record Steps(List<String> nodes, List<EdgeRelation> relations, List<Boolean> forward) {}

    private static Steps steps(String changedSymbolKey, List<PathHop> path) {
        List<String> nodes = new ArrayList<>(List.of(changedSymbolKey));
        List<EdgeRelation> relations = new ArrayList<>();
        List<Boolean> forward = new ArrayList<>();
        for (PathHop hop : path) {
            String current = nodes.getLast();
            boolean towardChange = hop.targetKey().equals(current); // the edge points at what we came from
            nodes.add(towardChange ? hop.sourceKey() : hop.targetKey());
            relations.add(hop.relation());
            forward.add(towardChange);
        }
        return new Steps(nodes, relations, forward);
    }
}
