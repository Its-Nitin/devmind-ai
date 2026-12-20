package com.devmind.impact.internal.domain;

/** What a finding rests on (GEN-2, AI-12). Matches {@code risk_finding.basis} (step 9). */
public enum Basis {
    /** A deterministic fact from the index and the diff. */
    VERIFIED,
    /** A model's judgement, validated against the evidence but not proven (step 8). */
    INFERRED
}
