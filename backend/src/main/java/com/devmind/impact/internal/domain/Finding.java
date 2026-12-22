package com.devmind.impact.internal.domain;

import java.util.List;
import java.util.Objects;

/**
 * A risk of the change (a {@code risk_finding} row, step 9).
 *
 * @param rationale for VERIFIED findings, generated from a template with the facts filled in; no model involved. For
 *     INFERRED ones, the model's text: untrusted, shown as the model's claim
 * @param evidence the lines it rests on, never empty
 * @param recommendedChecks what to check for this finding; the model's suggestions, empty for VERIFIED findings
 */
public record Finding(
        Category category,
        Severity severity,
        Confidence confidence,
        Basis basis,
        String title,
        String rationale,
        List<EvidenceRef> evidence,
        List<String> recommendedChecks) {

    /** @throws IllegalArgumentException if there's no evidence */
    public Finding {
        Objects.requireNonNull(category, "category");
        Objects.requireNonNull(severity, "severity");
        Objects.requireNonNull(confidence, "confidence");
        Objects.requireNonNull(basis, "basis");
        Objects.requireNonNull(title, "title");
        Objects.requireNonNull(rationale, "rationale");
        evidence = List.copyOf(evidence);
        recommendedChecks = List.copyOf(recommendedChecks);
        if (evidence.isEmpty()) {
            throw new IllegalArgumentException("a finding needs evidence");
        }
    }

    /** A deterministic finding: {@link Basis#VERIFIED}, {@link Confidence#HIGH}. */
    public static Finding verified(
            Category category, Severity severity, String title, String rationale, List<EvidenceRef> evidence) {
        return new Finding(category, severity, Confidence.HIGH, Basis.VERIFIED, title, rationale, evidence, List.of());
    }
}
