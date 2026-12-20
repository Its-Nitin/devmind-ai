package com.devmind.impact.internal.domain;

/** How much a finding matters, weakest first. Matches {@code risk_finding.severity} (step 9). */
public enum Severity {
    LOW,
    MEDIUM,
    HIGH
}
