package com.devmind.impact.internal.domain;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

/**
 * What the model must return for {@code impact-risk} (M5 step 8): the JSON schema sent to the model is generated from
 * this record, and the same constraints are checked on the answer (AI-3). An empty list is a valid answer.
 */
public record RiskModelOutput(@NotNull @Size(max = 10) List<@Valid RiskItem> findings) {}
