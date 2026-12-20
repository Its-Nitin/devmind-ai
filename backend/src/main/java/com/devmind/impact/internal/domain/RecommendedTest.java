package com.devmind.impact.internal.domain;

import java.util.List;
import java.util.Objects;

/**
 * A test to run against head, with why (step 6).
 *
 * @param testSymbolKey the test method, or the test class for {@link Granularity#CLASS}
 * @param path the head file it's declared in
 * @param confidence the strongest reason's
 * @param reasons the strongest first; the others are secondary
 */
public record RecommendedTest(
        String testSymbolKey,
        String path,
        int startLine,
        int endLine,
        Granularity granularity,
        Confidence confidence,
        List<TestReason> reasons) {

    /** What to run. */
    public enum Granularity {
        METHOD,
        /** Every test method of the class. */
        CLASS
    }

    /** @throws IllegalArgumentException if there's no reason */
    public RecommendedTest {
        Objects.requireNonNull(testSymbolKey, "testSymbolKey");
        Objects.requireNonNull(path, "path");
        Objects.requireNonNull(granularity, "granularity");
        Objects.requireNonNull(confidence, "confidence");
        reasons = List.copyOf(reasons);
        if (reasons.isEmpty()) {
            throw new IllegalArgumentException("a recommendation needs a reason");
        }
    }
}
