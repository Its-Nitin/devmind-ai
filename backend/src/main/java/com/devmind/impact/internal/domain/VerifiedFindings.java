package com.devmind.impact.internal.domain;

import java.util.ArrayList;
import java.util.List;

/** Runs every deterministic rule of M5 step 7, in a fixed order, so reports are stable. */
public final class VerifiedFindings {

    private static final List<FindingRule> RULES = List.of(
            new PublicSignatureChangeRule(),
            new DanglingReferenceRule(),
            new SecuritySensitiveRule(),
            new TransactionBoundaryRule(),
            new HttpContractRule(),
            new NoReachableTestRule(),
            new BlastRadiusRule());

    private VerifiedFindings() {}

    /** Returns every rule's findings and unknowns, rule by rule. */
    public static FindingRule.Result evaluate(FindingContext context) {
        List<Finding> findings = new ArrayList<>();
        List<Unknown> unknowns = new ArrayList<>();
        for (FindingRule rule : RULES) {
            FindingRule.Result result = rule.apply(context);
            findings.addAll(result.findings());
            unknowns.addAll(result.unknowns());
        }
        return new FindingRule.Result(findings, unknowns);
    }
}
