package com.devmind.impact.internal.domain;

/**
 * The tunable bounds of the VERIFIED rules (GEN-6), from {@code devmind.impact.*}.
 *
 * @param apiCallersHigh callers from which a public signature change is HIGH rather than MEDIUM
 * @param blastRadius impacted symbols from which the change gets a blast-radius finding
 */
public record FindingThresholds(int apiCallersHigh, int blastRadius) {}
