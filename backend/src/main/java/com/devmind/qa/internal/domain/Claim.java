package com.devmind.qa.internal.domain;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;

/**
 * One statement of an answer and the evidence it cites (ADR-0008). The IDs only have the right shape here; step 4
 * checks they were actually provided.
 *
 * @param text the statement
 * @param evidenceIds the cited evidence, e.g. {@code E3}
 */
public record Claim(
        @NotBlank @Size(max = 1000) String text,
        @NotEmpty @Size(max = 8) List<@Pattern(regexp = "E\\d{1,3}") String> evidenceIds) {}
