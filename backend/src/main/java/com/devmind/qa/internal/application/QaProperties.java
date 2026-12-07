package com.devmind.qa.internal.application;

import com.devmind.qa.internal.domain.AbstentionGate;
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
 * Q&amp;A settings, {@code devmind.qa.*} (SPRING-1, GEN-6). Values are in {@code application.yaml}.
 *
 * @param abstain the abstention gate's thresholds, calibrated on the dev split (AI-9)
 * @param answer the {@code qa-answer} model call's budget (AI-8)
 */
@Validated
@ConfigurationProperties("devmind.qa")
record QaProperties(
        @Valid @NotNull Abstain abstain, @Valid @NotNull Answer answer) {

    /**
     * See {@link AbstentionGate}; {@code evaluation/reports/abstention-calibration.md} records how they were chosen.
     *
     * @param minVectorSimilarity cosine similarity the best packed evidence item needs
     * @param minLexicalScore {@code ts_rank_cd} the lexical retriever's rank-1 chunk needs
     */
    record Abstain(
            @DecimalMin("0.0") @DecimalMax("1.0") double minVectorSimilarity,
            @DecimalMin("0.0") @DecimalMax("100.0") double minLexicalScore) {

        AbstentionGate.Thresholds thresholds() {
            return new AbstentionGate.Thresholds(minVectorSimilarity, minLexicalScore);
        }
    }

    /**
     * @param maxOutputTokens the output budget; the chat config may lower it
     * @param temperature sampling temperature
     * @param timeout the limit per attempt; the chat config may lower it
     */
    record Answer(
            @Min(1) @Max(32_768) int maxOutputTokens,
            @DecimalMin("0.0") @DecimalMax("2.0") double temperature,

            @NotNull @DurationMin(seconds = 1) @DurationMax(minutes = 30)
            Duration timeout) {}
}
