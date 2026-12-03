package com.devmind.qa.internal.domain;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

/**
 * What the model must return for {@code qa-answer} (architecture §8.2). Untrusted until validated: the JSON schema
 * sent to the model is generated from this record, and the same constraints are checked on the answer (AI-3). Evidence
 * IDs are resolved and checked against the provided set afterwards (AI-5, step 4).
 *
 * @param answer the answer text; may contain inline {@code [E3]} markers
 * @param claims the statements the answer makes, each with the evidence it rests on
 * @param uncertainties what the model is unsure about, or what evidence is missing
 * @param suggestedTests tests worth running, only where the evidence shows what to test
 * @param insufficientEvidence whether the evidence doesn't answer the question
 */
public record QaModelOutput(
        @NotBlank @Size(max = 6000) String answer,
        @NotNull @Size(max = 20) List<@Valid Claim> claims,
        @NotNull @Size(max = 10) List<@NotBlank String> uncertainties,
        @NotNull @Size(max = 10) List<@NotBlank String> suggestedTests,
        boolean insufficientEvidence) {}
