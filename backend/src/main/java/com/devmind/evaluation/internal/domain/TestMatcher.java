package com.devmind.evaluation.internal.domain;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Matches recommended tests against the tests a mutation made fail (M5 step 12, defined before the first run).
 *
 * <p>Failing tests are Surefire names, {@code fully.qualified.Class#method}, with the <b>concrete</b> class that ran
 * them. Recommendations are index keys: a method {@code fully.qualified.Class#method(Params)}, or a class {@code
 * fully.qualified.Class} for every test method in it. A recommendation covers a failing test when:
 *
 * <ul>
 *   <li>its class is the failing test's class, or a class the failing test's class extends in the repository (an
 *       abstract base such as {@code AbstractClinicServiceTests} covers the same method run by each of its
 *       subclasses); and
 *   <li>it's class-level, or its method has the failing test's name (parameters are ignored: test methods take
 *       none, and Surefire doesn't print them).
 * </ul>
 *
 * Nested classes are compared with {@code .}: Surefire writes {@code Outer$Inner}, the index {@code Outer.Inner}.
 */
public final class TestMatcher {

    private TestMatcher() {}

    /**
     * A recommended test.
     *
     * @param key the index key: a method, or a class when {@code classLevel}
     * @param confidence {@code HIGH}, {@code MEDIUM} or {@code LOW}
     */
    public record Recommendation(String key, boolean classLevel, String confidence) {

        public Recommendation {
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(confidence, "confidence");
        }

        /** The class the recommendation is in, or is. */
        String className() {
            if (classLevel) {
                return key;
            }
            int hash = key.indexOf('#');
            return hash < 0 ? key : key.substring(0, hash);
        }

        /** The method's name without parameters; empty for a class-level recommendation. */
        String methodName() {
            if (classLevel) {
                return "";
            }
            int hash = key.indexOf('#');
            int paren = key.indexOf('(', hash + 1);
            return key.substring(hash + 1, paren < 0 ? key.length() : paren);
        }
    }

    /**
     * What a set of recommendations covers.
     *
     * @param coveredFailing failing tests some recommendation covers
     * @param hits recommendations that cover at least one failing test
     * @param failingClasses the failing tests' classes
     * @param coveredClasses failing classes that some recommendation's class is, or is a superclass of
     */
    public record Match(
            Set<String> coveredFailing,
            List<Recommendation> hits,
            Set<String> failingClasses,
            Set<String> coveredClasses) {

        public Match {
            coveredFailing = Set.copyOf(coveredFailing);
            hits = List.copyOf(hits);
            failingClasses = Set.copyOf(failingClasses);
            coveredClasses = Set.copyOf(coveredClasses);
        }
    }

    /**
     * Matches {@code recommendations} against {@code failing}.
     *
     * @param superclasses for a concrete test class, every class it extends in the repository, transitively; a class
     *     that isn't a key extends nothing in the repository
     */
    public static Match match(
            List<Recommendation> recommendations, Set<String> failing, Map<String, Set<String>> superclasses) {
        Set<String> covered = new LinkedHashSet<>();
        Set<String> failingClasses = new LinkedHashSet<>();
        Set<String> coveredClasses = new LinkedHashSet<>();
        List<Recommendation> hits = recommendations.stream()
                .filter(recommendation -> {
                    boolean hit = false;
                    for (String test : failing) {
                        if (covers(recommendation, test, superclasses)) {
                            covered.add(test);
                            hit = true;
                        }
                    }
                    return hit;
                })
                .toList();
        for (String test : failing) {
            String className = className(test);
            failingClasses.add(className);
            boolean classCovered = recommendations.stream()
                    .anyMatch(recommendation -> lineage(className, superclasses).contains(recommendation.className()));
            if (classCovered) {
                coveredClasses.add(className);
            }
        }
        return new Match(covered, hits, failingClasses, coveredClasses);
    }

    /** Whether {@code recommendation} covers the failing test {@code test} ({@code Class#method}). */
    static boolean covers(Recommendation recommendation, String test, Map<String, Set<String>> superclasses) {
        if (!lineage(className(test), superclasses).contains(recommendation.className())) {
            return false;
        }
        return recommendation.classLevel() || recommendation.methodName().equals(methodName(test));
    }

    /** {@code className} and the classes it extends in the repository. */
    private static Set<String> lineage(String className, Map<String, Set<String>> superclasses) {
        Set<String> lineage = new LinkedHashSet<>();
        lineage.add(className);
        lineage.addAll(superclasses.getOrDefault(className, Set.of()));
        return lineage;
    }

    /** The class of a Surefire test name, with nested classes written as the index writes them. */
    static String className(String test) {
        int hash = test.indexOf('#');
        return (hash < 0 ? test : test.substring(0, hash)).replace('$', '.');
    }

    private static String methodName(String test) {
        int hash = test.indexOf('#');
        return hash < 0 ? "" : test.substring(hash + 1);
    }
}
