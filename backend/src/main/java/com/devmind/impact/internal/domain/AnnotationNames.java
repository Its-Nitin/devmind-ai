package com.devmind.impact.internal.domain;

import java.util.List;
import java.util.Optional;
import java.util.Set;

/** Matches annotations as indexed (full source text, e.g. {@code @org.x.Secured("ADMIN")}) by simple name. */
final class AnnotationNames {

    private AnnotationNames() {}

    /** Returns the first of {@code annotations} whose simple name is one of {@code names}. */
    static Optional<String> find(List<String> annotations, Set<String> names) {
        return annotations.stream()
                .filter(annotation -> names.contains(simpleName(annotation)))
                .findFirst();
    }

    static boolean has(List<String> annotations, Set<String> names) {
        return find(annotations, names).isPresent();
    }

    /** {@code @a.b.Name(args)} → {@code Name}. */
    static String simpleName(String annotation) {
        String name = annotation.startsWith("@") ? annotation.substring(1) : annotation;
        int arguments = name.indexOf('(');
        if (arguments >= 0) {
            name = name.substring(0, arguments);
        }
        return name.substring(name.lastIndexOf('.') + 1).strip();
    }
}
