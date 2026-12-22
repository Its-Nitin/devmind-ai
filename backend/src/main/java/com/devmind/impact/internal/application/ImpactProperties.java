package com.devmind.impact.internal.application;

import com.devmind.impact.internal.domain.FindingThresholds;
import com.devmind.impact.internal.domain.RiskEvidencePacker;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.hibernate.validator.constraints.time.DurationMax;
import org.hibernate.validator.constraints.time.DurationMin;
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
 * @param graphMaxNodes nodes of an analysis graph at most (step 9); reading only, so not part of the analysis config
 * @param risk the {@code impact-risk} model call (step 8)
 */
@Validated
@ConfigurationProperties("devmind.impact")
record ImpactProperties(
        @Min(1) @Max(10) int traversalDepth,
        @Min(1) @Max(5_000) int maxSeeds,
        @Min(1) @Max(10_000) int maxImpacted,
        @Min(1) @Max(1_000) int apiCallersHigh,
        @Min(1) @Max(10_000) int blastRadius,
        @Min(1) @Max(1_000) int graphMaxNodes,
        @Valid @NotNull Risk risk) {

    FindingThresholds thresholds() {
        return new FindingThresholds(apiCallersHigh, blastRadius);
    }

    /**
     * The model call's budget (AI-8) and what the prompt may hold.
     *
     * @param maxOutputTokens the output budget; the chat config may lower it
     * @param temperature sampling temperature
     * @param timeout the limit per attempt; the chat config may lower it
     * @param contextBudgetTokens estimated tokens of all evidence blocks together, at ~4 characters per token
     * @param diffContextLines unchanged lines shown around each edit
     * @param maxBlockLines lines of one evidence block at most
     */
    record Risk(
            @Min(1) @Max(32_768) int maxOutputTokens,
            @DecimalMin("0.0") @DecimalMax("2.0") double temperature,

            @NotNull @DurationMin(seconds = 1) @DurationMax(minutes = 30)
            Duration timeout,

            @Min(100) @Max(100_000) int contextBudgetTokens,
            @Min(0) @Max(20) int diffContextLines,
            @Min(5) @Max(1_000) int maxBlockLines) {

        RiskEvidencePacker.Limits limits() {
            return new RiskEvidencePacker.Limits(contextBudgetTokens, diffContextLines, maxBlockLines);
        }
    }
}
