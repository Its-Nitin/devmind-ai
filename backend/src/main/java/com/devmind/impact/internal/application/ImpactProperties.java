package com.devmind.impact.internal.application;

import com.devmind.impact.internal.domain.FindingThresholds;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Impact analysis bounds, {@code devmind.impact.*} (SPRING-1, GEN-6). Defaults are in {@code application.yaml}. The
 * walks are also bounded by {@code devmind.indexing.graph} (fan-out, nodes, rows).
 *
 * @param traversalDepth hops walked back from each changed symbol; capped at {@code devmind.indexing.graph.max-depth}
 * @param maxSeeds changed symbols walked from; the rest are reported as an unknown
 * @param maxImpacted impacted symbols kept, nearest first; more makes the impact truncated
 * @param apiCallersHigh callers from which a public signature change is HIGH
 * @param blastRadius impacted symbols from which a change gets a blast-radius finding
 */
@Validated
@ConfigurationProperties("devmind.impact")
record ImpactProperties(
        @Min(1) @Max(10) int traversalDepth,
        @Min(1) @Max(5_000) int maxSeeds,
        @Min(1) @Max(10_000) int maxImpacted,
        @Min(1) @Max(1_000) int apiCallersHigh,
        @Min(1) @Max(10_000) int blastRadius) {

    FindingThresholds thresholds() {
        return new FindingThresholds(apiCallersHigh, blastRadius);
    }
}
