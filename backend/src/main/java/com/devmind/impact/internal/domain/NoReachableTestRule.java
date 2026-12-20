package com.devmind.impact.internal.domain;

import java.util.List;

/**
 * {@code TEST_GAP}: a changed method or constructor of main code that no recommended test covers, neither through the
 * graph nor by naming convention (the test plan's untested changes). MEDIUM.
 */
public final class NoReachableTestRule implements FindingRule {

    @Override
    public Result apply(FindingContext context) {
        return Result.of(context.tests().untested().stream()
                .map(change -> Finding.verified(
                        Category.TEST_GAP,
                        Severity.MEDIUM,
                        "No test reaches %s".formatted(change.current().name()),
                        "%s, and no test of head reaches it through calls, type uses or overrides, or is named after"
                                        .formatted(change.describe())
                                + " its type.",
                        List.of(EvidenceRef.of(change.side(), change.current()))))
                .toList());
    }
}
