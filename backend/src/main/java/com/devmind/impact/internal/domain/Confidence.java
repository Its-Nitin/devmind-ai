package com.devmind.impact.internal.domain;

/** How sure a recommendation or finding is, weakest first. Matches {@code risk_finding.confidence} (step 9). */
public enum Confidence {
    LOW,
    MEDIUM,
    HIGH;

    /** For a test reached at {@code depth} hops from a change: 1 → HIGH, 2 → MEDIUM, deeper → LOW (step 6). */
    public static Confidence forDepth(int depth) {
        return depth <= 1 ? HIGH : depth == 2 ? MEDIUM : LOW;
    }
}
