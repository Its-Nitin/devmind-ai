package com.devmind.impact.internal.domain;

import java.util.List;

/** One deterministic rule of M5 step 7: facts in, VERIFIED findings (and what it couldn't check) out. */
public interface FindingRule {

    /** Applies the rule; never calls a model or reads the database. */
    Result apply(FindingContext context);

    /** What a rule found. */
    record Result(List<Finding> findings, List<Unknown> unknowns) {

        public Result {
            findings = List.copyOf(findings);
            unknowns = List.copyOf(unknowns);
        }

        public static Result of(List<Finding> findings) {
            return new Result(findings, List.of());
        }
    }
}
