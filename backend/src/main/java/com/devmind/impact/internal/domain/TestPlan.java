package com.devmind.impact.internal.domain;

import java.util.List;

/**
 * The tests to run for a change, and the changes no test was found for.
 *
 * @param tests strongest first
 * @param untested changed methods and constructors of main code that no recommended test covers: neither reaches them
 *     nor is named after their type
 */
public record TestPlan(List<RecommendedTest> tests, List<ChangedSymbol> untested) {

    public TestPlan {
        tests = List.copyOf(tests);
        untested = List.copyOf(untested);
    }
}
