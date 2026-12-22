package com.devmind.impact.internal.domain;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;

/**
 * One risk the model proposes (M5 step 8). Untrusted: the schema allows only the listed names, IDs of the right shape
 * and bounded text; {@link InferredFindings} then checks the IDs against the evidence the model was given (AI-5).
 *
 * <p>The structured-output schema has no enums, so category, severity and confidence are strings whose patterns list
 * the names of {@link Category}, {@link Severity} and {@link Confidence}; a test keeps them in step.
 *
 * @param evidenceIds diff blocks {@code D1..} and impacted symbols {@code E1..}
 * @param recommendedChecks what a reviewer should check or test for this risk
 */
public record RiskItem(
        @NotNull @Pattern(regexp = CATEGORIES) String category,
        @NotNull @Pattern(regexp = LEVELS) String severity,
        @NotNull @Pattern(regexp = LEVELS) String confidence,
        @NotBlank @Size(max = 200) String title,
        @NotBlank @Size(max = 2000) String rationale,
        @NotEmpty @Size(max = 8) List<@Pattern(regexp = "[DE]\\d{1,3}") String> evidenceIds,
        @NotNull @Size(max = 6) List<@NotBlank @Size(max = 300) String> recommendedChecks) {

    static final String CATEGORIES =
            "API_COMPATIBILITY|BROKEN_REFERENCE|TEST_GAP|SECURITY|DATA_INTEGRITY|API_CONTRACT|BLAST_RADIUS";
    static final String LEVELS = "LOW|MEDIUM|HIGH";
}
